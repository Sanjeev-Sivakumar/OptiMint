package com.optimint.sandbox.ui

import android.app.Application
import android.content.Intent
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.optimint.sandbox.OptiMintApplication
import com.optimint.sandbox.ble.BleTelemetry
import com.optimint.sandbox.ble.OptiMintBleTransport
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.AtomicBurnResult
import com.optimint.sandbox.data.ContactEntity
import com.optimint.sandbox.data.DueBillEntity
import com.optimint.sandbox.data.HolderMetricsEntity
import com.optimint.sandbox.data.LocalLedgerEntryEntity
import com.optimint.sandbox.data.MintedLeafEntity
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.data.OptiMintPrefs
import com.optimint.sandbox.data.PendingSyncItemEntity
import com.optimint.sandbox.data.SpentNonceEntity
import com.optimint.sandbox.elder.ElderIdleAnalysis
import com.optimint.sandbox.elder.ElderSweepEngine
import com.optimint.sandbox.ml.InvestmentForecastBundle
import com.optimint.sandbox.ml.InvestmentPredictor
import com.optimint.sandbox.ml.RankedInvestmentOption
import com.optimint.sandbox.network.OptiMintApiClient
import com.optimint.sandbox.optibeam.OptiBeamCodec
import com.optimint.sandbox.optibeam.OptiBeamLatticeFrame
import com.optimint.sandbox.optibeam.OptiBeamScanTelemetry
import com.optimint.sandbox.optibeam.OptiBeamTransferPacket
import com.optimint.sandbox.sync.SyncWorker
import com.optimint.sandbox.voice.LanguageOption
import com.optimint.sandbox.voice.SUPPORTED_LANGUAGES
import com.optimint.sandbox.watch.VoiceCommandOutcome
import com.optimint.sandbox.watch.WatchNotificationHelper
import com.optimint.sandbox.watch.WatchVoiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

enum class P2PTransportMode {
    OPTIBEAM_OPTICAL,
    BLE_GATT
}

data class PendingVoiceSweepRequest(
    val amountInr: Int,
    val floorInr: Int,
    val liquidityPreference: String,
    val payoutPreference: String,
    val selectedOption: RankedInvestmentOption? = null
)

data class PaymentReceipt(
    val transactionId: String,
    val recipientName: String,
    val recipientHandle: String,
    val amountInr: Int,
    val statusLabel: String,
    val timestampIso: String
)

data class VoiceChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val languageLabel: String = "",
    val action: String = "",
    val targetTab: Int? = null,
    val hasPendingConfirmation: Boolean = false,
    val timestampLabel: String = java.time.LocalTime.now().toString().take(5)
)

data class OptiMintUiState(
    val holderId: String = "",
    val personalUpiId: String = "",
    val apiBaseUrl: String = "",
    val nluEndpoint: String = "",
    val nluToken: String = "",
    val isOnline: Boolean = false,
    val unspentLeafCount: Int = 0,
    val spentNonces: List<SpentNonceEntity> = emptyList(),
    val ledger: List<LocalLedgerEntryEntity> = emptyList(),
    val dueBills: List<DueBillEntity> = emptyList(),
    val contacts: List<ContactEntity> = emptyList(),
    val pendingSync: List<PendingSyncItemEntity> = emptyList(),
    val metrics: HolderMetricsEntity = HolderMetricsEntity(""),
    val idleAnalysis: ElderIdleAnalysis = ElderIdleAnalysis(0, 0, 0L, 0L),
    val statusMessage: String = "Ready for payments",
    val isBusy: Boolean = false,
    val transportMode: P2PTransportMode = P2PTransportMode.OPTIBEAM_OPTICAL,
    val optiBeamFrames: List<OptiBeamLatticeFrame> = emptyList(),
    val activeTransferAmountInr: Int = 0,
    val scanTelemetry: OptiBeamScanTelemetry = OptiBeamScanTelemetry(),
    val bleTelemetry: BleTelemetry = BleTelemetry(),
    val lastReceiveResult: String = "",
    val lastSettlementMs: Double? = null,
    val lastReplayGuardResult: String = "",
    val lastPaymentReceipt: PaymentReceipt? = null,
    val lowBalanceWarning: String = "",
    val selectedLanguage: LanguageOption = SUPPORTED_LANGUAGES.first(),
    val useWatchAudio: Boolean = false,
    val voiceStatus: String = "Tap the microphone and speak in your language",
    val lastVoiceOutcome: VoiceCommandOutcome? = null,
    val pendingVoiceSweepRequest: PendingVoiceSweepRequest? = null,
    val voiceNavSubMode: Int? = null,
    val isVoiceChatOpen: Boolean = false,
    val voiceChatMessages: List<VoiceChatMessage> = emptyList(),
    val activePartialTranscript: String = "",
    val isVoiceListening: Boolean = false,
    val isVoiceProcessing: Boolean = false,
    val hasPendingVoiceOperation: Boolean = false,
    val dashboardPlanDismissed: Boolean = false,
    val dashboardWeeklyPlanAmountInr: Int = 0,
    val dashboardWeeklyPlanReturnInr: Int = 0,
    val dashboardMonthlyPlanReturnInr: Int = 0,
    val dashboardWeeklyPlanOption: RankedInvestmentOption? = null,
    val investmentAmountInr: Int = 2000,
    val investmentDurationMonths: Int = 12,
    val financialGoal: String = "Steady savings",
    val riskPreference: String = "Lower risk",
    val liquidityPreference: String = "Instant withdrawal",
    val payoutPreference: String = "Weekly payout",
    val investPreferenceQuery: String = "",
    val selectedInvestmentOptionId: String = "fixed_income_treasury",
    val forecast: InvestmentForecastBundle = InvestmentPredictor.computeForecast(2000, 12, "Steady savings", "", "Lower risk", "fixed_income_treasury")
)

@OptIn(ExperimentalCoroutinesApi::class)
class OptiMintViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as OptiMintApplication
    private val db = OptiMintDatabase.getInstance(application)
    private val dao = db.dao()
    private val prefs = OptiMintPrefs(application)
    private val api = OptiMintApiClient()
    private val voiceManager = WatchVoiceManager(application, viewModelScope)
    private val bleTransport = OptiMintBleTransport(application, viewModelScope)

    private val _holderId = MutableStateFlow(prefs.holderId)
    private val _apiBaseUrl = MutableStateFlow(prefs.apiBaseUrl)
    private val _nluEndpoint = MutableStateFlow(prefs.nluEndpoint)
    private val _nluToken = MutableStateFlow(prefs.nluToken)
    private val _statusMessage = MutableStateFlow("Ready for payments")
    private val _isBusy = MutableStateFlow(false)
    private val _transportMode = MutableStateFlow(P2PTransportMode.OPTIBEAM_OPTICAL)
    private val _optiBeamFrames = MutableStateFlow<List<OptiBeamLatticeFrame>>(emptyList())
    private val _activeTransferAmountInr = MutableStateFlow(0)
    private val _scanTelemetry = MutableStateFlow(OptiBeamScanTelemetry())
    private val _bleTelemetry = MutableStateFlow(BleTelemetry())
    private val _lastReceiveResult = MutableStateFlow("")
    private val _lastSettlementMs = MutableStateFlow<Double?>(null)
    private val _lastReplayGuardResult = MutableStateFlow("")
    private val _lastPaymentReceipt = MutableStateFlow<PaymentReceipt?>(null)
    private val _selectedLanguage = MutableStateFlow(
        SUPPORTED_LANGUAGES.firstOrNull { it.bcp47 == prefs.selectedLanguageCode } ?: SUPPORTED_LANGUAGES.first()
    )
    private val _useWatchAudio = MutableStateFlow(false)
    private val _voiceStatus = MutableStateFlow("Tap the microphone and speak in your language")
    private val _lastVoiceOutcome = MutableStateFlow<VoiceCommandOutcome?>(null)
    private val _pendingVoiceSweepRequest = MutableStateFlow<PendingVoiceSweepRequest?>(null)
    private val _voiceNavSubMode = MutableStateFlow<Int?>(null)
    private val _isVoiceChatOpen = MutableStateFlow(false)
    private val _voiceChatMessages = MutableStateFlow<List<VoiceChatMessage>>(emptyList())
    private val _activePartialTranscript = MutableStateFlow("")
    private val _isVoiceListening = MutableStateFlow(false)
    private val _isVoiceProcessing = MutableStateFlow(false)
    private val _hasPendingVoiceOperation = MutableStateFlow(false)
    private val _dashboardPlanDismissed = MutableStateFlow(false)
    private val _investmentAmountInr = MutableStateFlow(2000)
    private var previewJob: Job? = null
    private val _investmentDurationMonths = MutableStateFlow(12)
    private val _financialGoal = MutableStateFlow("Steady savings")
    private val _riskPreference = MutableStateFlow("Lower risk")
    private val _liquidityPreference = MutableStateFlow(prefs.liquidityPreference)
    private val _payoutPreference = MutableStateFlow(prefs.payoutPreference)
    private val _investPreferenceQuery = MutableStateFlow("")
    private val _selectedInvestmentOptionId = MutableStateFlow("fixed_income_treasury")

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (!prefs.demoSeeded) {
                dao.seedInitialDemoPortfolioIfEmpty(_holderId.value)
                prefs.demoSeeded = true
            }
        }
    }

    private val unspentCountFlow = _holderId.flatMapLatest { dao.observeUnspentLeafCount(it) }
    private val spentFlow = _holderId.flatMapLatest { dao.observeSpentNonces(it) }
    private val ledgerFlow = _holderId.flatMapLatest { dao.observeLedger(it) }
    private val billsFlow = _holderId.flatMapLatest { dao.observeDueBills(it) }
    private val contactsFlow = _holderId.flatMapLatest { dao.observeContacts(it) }
    private val syncFlow = _holderId.flatMapLatest { dao.observePendingSync(it) }
    private val metricsFlow = _holderId.flatMapLatest { dao.observeMetrics(it) }

    val uiState: StateFlow<OptiMintUiState> = combine(
        combine(_holderId, _apiBaseUrl, app.connectivityObserver.isOnline, _nluEndpoint, _nluToken) { h, u, o, ne, nt ->
            listOf(h, u, o, ne, nt)
        },
        combine(unspentCountFlow, spentFlow, ledgerFlow, contactsFlow) { u, s, l, c -> listOf(u, s, l, c) },
        combine(billsFlow, syncFlow, metricsFlow, _dashboardPlanDismissed) { b, p, m, d -> listOf(b, p, m, d) },
        combine(_statusMessage, _isBusy, _transportMode, _optiBeamFrames, _scanTelemetry, _activeTransferAmountInr) { arr ->
            arr.toList()
        },
        combine(
            combine(_bleTelemetry, _lastReceiveResult, _lastSettlementMs, _lastReplayGuardResult, _lastPaymentReceipt) { bt, r, ms, rg, rc ->
                listOf(bt, r, ms, rg, rc)
            },
            combine(
                combine(_selectedLanguage, _useWatchAudio, _voiceStatus, _lastVoiceOutcome, _pendingVoiceSweepRequest, _voiceNavSubMode) { arr ->
                    listOf(arr[0], arr[1], arr[2], arr[3], arr[4], arr[5])
                },
                combine(_isVoiceChatOpen, _voiceChatMessages, _activePartialTranscript, _isVoiceListening, _isVoiceProcessing, _hasPendingVoiceOperation) { arr ->
                    listOf(arr[0], arr[1], arr[2], arr[3], arr[4], arr[5])
                }
            ) { vCore, vChat -> vCore + vChat },
            combine(
                _investmentAmountInr,
                _investmentDurationMonths,
                _financialGoal,
                _riskPreference,
                _investPreferenceQuery,
                _liquidityPreference,
                _payoutPreference,
                _selectedInvestmentOptionId
            ) { arr ->
                listOf(arr[0], arr[1], arr[2], arr[3], arr[4], arr[5], arr[6], arr[7])
            }
        ) { p2p, voice, inv -> Triple(p2p, voice, inv) }
    ) { env, room1, room2, ui1, extra ->
        val holderId = env[0] as String
        val apiUrl = env[1] as String
        val online = env[2] as Boolean
        val nluEndpoint = env[3] as String
        val nluToken = env[4] as String
        val unspentCount = room1[0] as Int
        @Suppress("UNCHECKED_CAST")
        val spent = room1[1] as List<SpentNonceEntity>
        @Suppress("UNCHECKED_CAST")
        val ledger = room1[2] as List<LocalLedgerEntryEntity>
        @Suppress("UNCHECKED_CAST")
        val contacts = room1[3] as List<ContactEntity>
        @Suppress("UNCHECKED_CAST")
        val bills = room2[0] as List<DueBillEntity>
        @Suppress("UNCHECKED_CAST")
        val pending = room2[1] as List<PendingSyncItemEntity>
        val metricsRaw = room2[2] as HolderMetricsEntity?
        val planDismissed = room2[3] as Boolean
        val metrics = metricsRaw ?: HolderMetricsEntity(holderId)
        val idle = ElderSweepEngine.computeIdleAnalysis(unspentCount, ledger)

        val spareCapital = maxOf(0, unspentCount - metrics.protectedPrincipalFloorInr)
        val dashBundle = InvestmentPredictor.computeForecast(
            investmentAmountInr = maxOf(spareCapital, 500),
            durationMonths = 12,
            financialGoal = "Elder zero-loss weekly growth",
            preferenceQuery = "safe elder capital shield",
            riskPreference = "Lower risk"
        )
        val dashOption = dashBundle.rankedOptions.first()
        val dashWeekly = if (spareCapital > 0) {
            maxOf(1, kotlin.math.round((spareCapital * (dashOption.expectedAnnualRatePct / 100f)) / 52.0).toInt())
        } else 0
        val dashMonthly = if (spareCapital > 0) {
            maxOf(1, kotlin.math.round((spareCapital * (dashOption.expectedAnnualRatePct / 100f)) / 12.0).toInt())
        } else 0

        val autoPayDue = bills.filter { it.status.equals("Due", ignoreCase = true) && it.autoPayEnabled }.sumOf { it.amountInr }
        val lowBalanceMsg = if (autoPayDue > 0 && unspentCount < autoPayDue) {
            "Low vault balance: add ₹${autoPayDue - unspentCount} to cover upcoming automatic bills"
        } else {
            ""
        }

        val (p2p, voice, inv) = extra
        val invAmount = inv[0] as Int
        val invDuration = inv[1] as Int
        val invGoal = inv[2] as String
        val invRisk = inv[3] as String
        val invQuery = inv[4] as String
        val invLiquidity = inv[5] as String
        val invPayout = inv[6] as String
        val invOptionId = inv[7] as String

        val forecast = InvestmentPredictor.computeForecast(
            investmentAmountInr = invAmount,
            durationMonths = invDuration,
            financialGoal = invGoal,
            preferenceQuery = invQuery,
            riskPreference = invRisk,
            selectedOptionId = invOptionId
        )

        @Suppress("UNCHECKED_CAST")
        val frames = ui1[3] as List<OptiBeamLatticeFrame>
        @Suppress("UNCHECKED_CAST")
        val voiceMsgs = voice[7] as List<VoiceChatMessage>

        OptiMintUiState(
            holderId = holderId,
            personalUpiId = "${holderId.replace("-", ".")}@optimint",
            apiBaseUrl = apiUrl,
            nluEndpoint = nluEndpoint,
            nluToken = nluToken,
            isOnline = online,
            unspentLeafCount = unspentCount,
            spentNonces = spent,
            ledger = ledger,
            dueBills = bills,
            contacts = contacts,
            pendingSync = pending,
            metrics = metrics,
            idleAnalysis = idle,
            statusMessage = ui1[0] as String,
            isBusy = ui1[1] as Boolean,
            transportMode = ui1[2] as P2PTransportMode,
            optiBeamFrames = frames,
            activeTransferAmountInr = ui1[5] as Int,
            scanTelemetry = ui1[4] as OptiBeamScanTelemetry,
            bleTelemetry = p2p[0] as BleTelemetry,
            lastReceiveResult = p2p[1] as String,
            lastSettlementMs = p2p[2] as Double?,
            lastReplayGuardResult = p2p[3] as String,
            lastPaymentReceipt = p2p[4] as PaymentReceipt?,
            lowBalanceWarning = lowBalanceMsg,
            selectedLanguage = voice[0] as LanguageOption,
            useWatchAudio = voice[1] as Boolean,
            voiceStatus = voice[2] as String,
            lastVoiceOutcome = voice[3] as VoiceCommandOutcome?,
            pendingVoiceSweepRequest = voice[4] as PendingVoiceSweepRequest?,
            voiceNavSubMode = voice[5] as Int?,
            isVoiceChatOpen = voice[6] as Boolean,
            voiceChatMessages = voiceMsgs,
            activePartialTranscript = voice[8] as String,
            isVoiceListening = voice[9] as Boolean,
            isVoiceProcessing = voice[10] as Boolean,
            hasPendingVoiceOperation = voice[11] as Boolean,
            dashboardPlanDismissed = planDismissed,
            dashboardWeeklyPlanAmountInr = spareCapital,
            dashboardWeeklyPlanReturnInr = dashWeekly,
            dashboardMonthlyPlanReturnInr = dashMonthly,
            dashboardWeeklyPlanOption = dashOption,
            investmentAmountInr = invAmount,
            investmentDurationMonths = invDuration,
            financialGoal = invGoal,
            riskPreference = invRisk,
            liquidityPreference = invLiquidity,
            payoutPreference = invPayout,
            investPreferenceQuery = invQuery,
            selectedInvestmentOptionId = invOptionId,
            forecast = forecast
        )
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        OptiMintUiState(
            holderId = prefs.holderId,
            personalUpiId = "${prefs.holderId.replace("-", ".")}@optimint",
            apiBaseUrl = prefs.apiBaseUrl,
            nluEndpoint = prefs.nluEndpoint,
            nluToken = prefs.nluToken
        )
    )

    fun clearPaymentReceipt() {
        _lastPaymentReceipt.value = null
    }

    fun setTransportMode(mode: P2PTransportMode) {
        if (_transportMode.value == mode) return
        stopP2PSend()
        bleTransport.stopReceiver()
        _transportMode.value = mode
        _statusMessage.value = (if (mode == P2PTransportMode.OPTIBEAM_OPTICAL) {
            "Optibeam optical transfer selected"
        } else {
            "Ble gatt nearby transfer selected"
        }).toUiSentenceCase()
    }

    fun updateLiquidityPreference(pref: String) {
        prefs.liquidityPreference = pref
        _liquidityPreference.value = prefs.liquidityPreference
    }

    fun updatePayoutPreference(pref: String) {
        prefs.payoutPreference = pref
        _payoutPreference.value = prefs.payoutPreference
    }

    fun updateProtectedPrincipalFloor(floorInr: Int) {
        val safeFloor = maxOf(0, floorInr)
        viewModelScope.launch(Dispatchers.IO) {
            val holder = _holderId.value
            val cur = dao.getMetrics(holder) ?: HolderMetricsEntity(holder)
            if (cur.protectedPrincipalFloorInr != safeFloor) {
                dao.upsertMetrics(cur.copy(protectedPrincipalFloorInr = safeFloor))
            }
        }
    }

    fun testReplayGuard() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val holder = _holderId.value
                val outcome = withContext(Dispatchers.IO) {
                    var spentLeaf = dao.getMostRecentSpentLeaf(holder)
                    if (spentLeaf == null) {
                        val sample = dao.getUnspentLeaves(holder, 1).firstOrNull()
                        if (sample != null) {
                            dao.burnNoncesAtomically(
                                holderId = holder,
                                voucherId = sample.voucherId,
                                nonces = listOf(sample.nonce),
                                amountInr = 1,
                                hopChain = listOf(holder, "Replay audit"),
                                isIncomingTransfer = false,
                                note = "Replay guard baseline spend"
                            )
                            spentLeaf = sample
                        }
                    }
                    if (spentLeaf == null) {
                        null
                    } else {
                        dao.burnNoncesAtomically(
                            holderId = holder,
                            voucherId = spentLeaf.voucherId,
                            nonces = listOf(spentLeaf.nonce),
                            amountInr = 1,
                            hopChain = listOf(holder, "Replay test"),
                            isIncomingTransfer = false,
                            note = "Replay guard test"
                        )
                    }
                }
                if (outcome is AtomicBurnResult.ReplayBlocked) {
                    val ms = outcome.elapsedNs / 1_000_000.0
                    _lastSettlementMs.value = ms
                    _lastReplayGuardResult.value = "Replay blocked (${outcome.blockedReplayCount})"
                    _statusMessage.value = "Replay blocked: duplicate nonce prevented".toUiSentenceCase()
                } else {
                    _statusMessage.value = "Add vault cash first to test replay guard".toUiSentenceCase()
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun updateSettings(newApiUrl: String, newHolderId: String, newNluEndpoint: String, newNluToken: String) {
        if (newApiUrl.isNotBlank()) {
            prefs.apiBaseUrl = newApiUrl
            _apiBaseUrl.value = prefs.apiBaseUrl
        }
        if (newHolderId.isNotBlank()) {
            prefs.holderId = newHolderId
            _holderId.value = prefs.holderId
        }
        if (newNluEndpoint.isNotBlank() && !newNluEndpoint.startsWith("Configured")) {
            prefs.nluEndpoint = newNluEndpoint
            _nluEndpoint.value = prefs.nluEndpoint
        }
        if (newNluToken.isNotBlank() && !newNluToken.startsWith("Configured")) {
            prefs.nluToken = newNluToken
            _nluToken.value = prefs.nluToken
        }
        _statusMessage.value = "Settings updated"
    }

    fun consumePendingVoiceSweepRequest() {
        _pendingVoiceSweepRequest.value = null
    }

    fun consumeVoiceNavSubMode() {
        _voiceNavSubMode.value = null
    }

    fun loadVaultCash(amountInr: Int) {
        if (amountInr !in 1..50000) {
            _statusMessage.value = "Enter an amount between ₹1 and ₹50,000"
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val online = app.connectivityObserver.checkCurrentlyOnline()
                if (online) {
                    try {
                        val leaves = withContext(Dispatchers.IO) {
                            val (minted, _) = api.mintLeaves(_apiBaseUrl.value, _holderId.value, amountInr)
                            dao.recordMintedBundle(_holderId.value, minted, "Added ₹${minted.size} to Vault")
                            minted
                        }
                        _statusMessage.value = "Added ₹${leaves.size} to your vault"
                        return@launch
                    } catch (_: Exception) {
                    }
                }
                withContext(Dispatchers.IO) {
                    val holder = _holderId.value
                    val vid = "vch-${UUID.randomUUID().toString().take(8)}"
                    val now = System.currentTimeMillis()
                    val leaves = ArrayList<MintedLeafEntity>(amountInr)
                    val hashes = ArrayList<String>(amountInr)
                    for (i in 0 until amountInr) {
                        val nonce = "$vid-L$i-${UUID.randomUUID().toString().take(6)}"
                        val nh = TeeKeystoreVault.computeNonceHash(nonce)
                        val lh = TeeKeystoreVault.computeLeafHash(vid, i, nonce, 1)
                        hashes.add(lh)
                        leaves.add(
                            MintedLeafEntity(
                                nonceHash = nh,
                                voucherId = vid,
                                holderId = holder,
                                leafIndex = i,
                                nonce = nonce,
                                leafHash = lh,
                                merkleRoot = "",
                                hopChainJson = JSONArray(listOf(holder)).toString(),
                                issuerSignature = "",
                                issuerPublicKeyPem = TeeKeystoreVault.getHolderPublicKeyPem(),
                                amountInr = 1,
                                spent = false,
                                mintedAtMs = now
                            )
                        )
                    }
                    val root = TeeKeystoreVault.buildMerkleRoot(hashes)
                    dao.recordMintedBundle(holder, leaves.map { it.copy(merkleRoot = root) }, "Added ₹$amountInr to Vault")
                }
                _statusMessage.value = "Added ₹$amountInr to your vault"
            } catch (e: Exception) {
                _statusMessage.value = "Could not add money: ${e.message}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun setAsideForBills(amountInr: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val holder = _holderId.value
            val available = dao.countUnspentLeaves(holder)
            val clamped = amountInr.coerceIn(0, available)
            val cur = dao.getMetrics(holder) ?: HolderMetricsEntity(holder)
            dao.upsertMetrics(cur.copy(setAsideForBillsInr = clamped))
            _statusMessage.value = "Set aside ₹$clamped for upcoming bills"
        }
    }

    fun sendToContactOrUpi(
        recipientName: String,
        recipientHandle: String,
        amountInr: Int,
        showReceiptDialog: Boolean = true
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val holder = _holderId.value
                val available = withContext(Dispatchers.IO) { dao.countUnspentLeaves(holder) }
                if (amountInr !in 1..available) {
                    val err = "Payment failed: available balance is ₹$available"
                    _statusMessage.value = err
                    android.util.Log.w("OptiMint", "sendToContactOrUpi rejected: $err")
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    val leaves = dao.getUnspentLeaves(holder, amountInr)
                    val packet = OptiBeamCodec.buildSignedTransferPacket(
                        leaves,
                        amountInr,
                        recipientHandle.ifBlank { recipientName }
                    )
                    val frames = if (_transportMode.value == P2PTransportMode.OPTIBEAM_OPTICAL) {
                        OptiBeamCodec.encodePacketToFrames(packet)
                    } else {
                        emptyList()
                    }
                    val burn = dao.burnNoncesAtomically(
                        holderId = holder,
                        voucherId = packet.voucherId,
                        nonces = leaves.map { it.nonce },
                        amountInr = amountInr,
                        hopChain = packet.hopChain,
                        isIncomingTransfer = false,
                        note = "Paid $recipientName"
                    )
                    if (burn is AtomicBurnResult.Success) {
                        val transferObj = JSONObject()
                            .put("voucher_id", packet.voucherId)
                            .put("nonce", packet.primaryNonce)
                            .put("hop_chain", JSONArray(packet.hopChain))
                            .put("amount_inr", packet.amountInr)
                            .put("signer_public_key_pem", packet.signerPublicKeyPem)
                            .put("signature", packet.signature)
                        val syncPayload = JSONObject()
                            .put("holder_id", holder)
                            .put("transfers", JSONArray().put(transferObj))
                        dao.enqueueSyncItem(
                            PendingSyncItemEntity(
                                holderId = holder,
                                kind = "RECONCILE_TRANSFER",
                                payloadJson = syncPayload.toString()
                            )
                        )
                    }
                    Triple(burn, packet, frames)
                }
                val burn = result.first
                val packet = result.second
                val frames = result.third
                if (burn is AtomicBurnResult.Success) {
                    if (app.connectivityObserver.checkCurrentlyOnline()) {
                        SyncWorker.enqueueImmediate(app)
                    }
                    if (_transportMode.value == P2PTransportMode.OPTIBEAM_OPTICAL && frames.isNotEmpty()) {
                        _activeTransferAmountInr.value = amountInr
                        _optiBeamFrames.value = frames
                        _voiceNavSubMode.value = 1
                    } else if (_transportMode.value == P2PTransportMode.BLE_GATT) {
                        _activeTransferAmountInr.value = amountInr
                        bleTransport.startSenderGattBroadcast(packet) { msg ->
                            _bleTelemetry.value = _bleTelemetry.value.copy(status = msg)
                        }
                        _voiceNavSubMode.value = 1
                    }
                    _lastSettlementMs.value = burn.elapsedNs / 1_000_000.0
                    _statusMessage.value = "Sent ₹$amountInr successfully — let receiver claim".toUiSentenceCase()
                    android.util.Log.i("OptiMint", "sendToContactOrUpi success amt=$amountInr frames=${frames.size} mode=${_transportMode.value}")
                    if (showReceiptDialog) {
                        _lastPaymentReceipt.value = PaymentReceipt(
                            transactionId = "OPT-${UUID.randomUUID().toString().take(8).uppercase()}",
                            recipientName = recipientName.ifBlank { recipientHandle },
                            recipientHandle = recipientHandle,
                            amountInr = amountInr,
                            statusLabel = "Payment sent successfully",
                            timestampIso = Instant.now().toString().take(19).replace("T", " ")
                        )
                    }
                } else {
                    _statusMessage.value = "Payment failed: duplicate payment blocked"
                    android.util.Log.w("OptiMint", "sendToContactOrUpi ReplayBlocked")
                }
            } catch (e: Exception) {
                val err = "Payment failed: ${e.message ?: "unknown error"}"
                _statusMessage.value = err
                android.util.Log.e("OptiMint", "sendToContactOrUpi exception", e)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun refreshOptiBeamPreview(amountInr: Int, hopLabel: String) {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            try {
                val holder = _holderId.value
                val available = withContext(Dispatchers.IO) { dao.countUnspentLeaves(holder) }
                if (available <= 0) {
                    android.util.Log.i("OptiMint", "refreshOptiBeamPreview skipped: available=$available holder=$holder")
                    _optiBeamFrames.value = emptyList()
                    return@launch
                }
                val safeAmt = amountInr.coerceIn(1, available)
                val safeHop = hopLabel.trim().ifBlank { "Nearby contact" }
                val frames = withContext(Dispatchers.IO) {
                    val leaves = dao.getUnspentLeaves(holder, safeAmt)
                    if (leaves.isEmpty()) return@withContext emptyList()
                    val packet = OptiBeamCodec.buildSignedTransferPacket(leaves, safeAmt, safeHop)
                    OptiBeamCodec.encodePacketToFrames(packet)
                }
                android.util.Log.i("OptiMint", "refreshOptiBeamPreview generated frames=${frames.size} amt=$safeAmt")
                _optiBeamFrames.value = frames
            } catch (e: IllegalArgumentException) {
                _optiBeamFrames.value = emptyList()
                _statusMessage.value = (e.message ?: "Hop limit exceeded").toUiSentenceCase()
            } catch (e: Exception) {
                android.util.Log.e("OptiMint", "refreshOptiBeamPreview failed", e)
                _statusMessage.value = (e.message ?: "Unable to encode optibeam frames").toUiSentenceCase()
            }
        }
    }

    fun generatePersonalOrTransferCode(amountInr: Int, recipientLabel: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val holder = _holderId.value
                val available = withContext(Dispatchers.IO) { dao.countUnspentLeaves(holder) }
                val safeAmt = if (amountInr > 0) amountInr else 1
                if (safeAmt > available) {
                    _statusMessage.value = "Available balance is ₹$available"
                    return@launch
                }
                val mode = _transportMode.value
                val result = withContext(Dispatchers.IO) {
                    val leaves = dao.getUnspentLeaves(holder, safeAmt)
                    val packet = OptiBeamCodec.buildSignedTransferPacket(
                        leaves,
                        safeAmt,
                        recipientLabel.ifBlank { "Nearby contact" }
                    )
                    val frames = if (mode == P2PTransportMode.OPTIBEAM_OPTICAL) {
                        OptiBeamCodec.encodePacketToFrames(packet)
                    } else {
                        emptyList()
                    }
                    val burn = dao.burnNoncesAtomically(
                        holderId = holder,
                        voucherId = packet.voucherId,
                        nonces = leaves.map { it.nonce },
                        amountInr = safeAmt,
                        hopChain = packet.hopChain,
                        isIncomingTransfer = false,
                        note = "Shared code for ₹$safeAmt"
                    )
                    Triple(packet, frames, burn)
                }

                if (result.third is AtomicBurnResult.Success) {
                    if (mode == P2PTransportMode.OPTIBEAM_OPTICAL) {
                        _optiBeamFrames.value = result.second
                        _statusMessage.value = "QR code ready"
                    } else {
                        _optiBeamFrames.value = emptyList()
                        bleTransport.startSenderGattBroadcast(result.first) { msg ->
                            _bleTelemetry.value = _bleTelemetry.value.copy(status = msg)
                        }
                    }
                }
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "Unable to generate code"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun stopP2PSend() {
        _optiBeamFrames.value = emptyList()
        _activeTransferAmountInr.value = 0
        bleTransport.stopSender()
    }

    fun startBleReceiveScan() {
        bleTransport.startReceiverScan(
            onTelemetry = { t -> _bleTelemetry.value = t },
            onPacketReceived = { packet, elapsedMs ->
                ingestDecodedTransferPacket(packet, elapsedMs, "Bluetooth")
            }
        )
    }

    fun stopBleReceiveScan() {
        bleTransport.stopReceiver()
        _bleTelemetry.value = BleTelemetry(status = "Bluetooth scan stopped")
    }

    private var lastTelemetryUpdateNs = 0L

    fun updateScanTelemetry(telemetry: OptiBeamScanTelemetry) {
        val now = System.nanoTime()
        val prev = _scanTelemetry.value
        val statusChanged = telemetry.crcStatus != prev.crcStatus || telemetry.ecdsaStatus != prev.ecdsaStatus
        if (statusChanged || (now - lastTelemetryUpdateNs) >= 400_000_000L) {
            lastTelemetryUpdateNs = now
            _scanTelemetry.value = telemetry
        }
    }

    suspend fun ingestDecodedTransferPacket(
        packet: OptiBeamTransferPacket,
        decodeElapsedMs: Long,
        channelLabel: String = "QR scan"
    ) {
        val holder = _holderId.value
        val updatedHops = if (packet.hopChain.lastOrNull() == holder) packet.hopChain else packet.hopChain + holder
        if (updatedHops.size > TeeKeystoreVault.MAX_HOP_LIMIT) {
            _lastReceiveResult.value = "Hop limit exceeded: max ${TeeKeystoreVault.MAX_HOP_LIMIT} hops".toUiSentenceCase()
            _statusMessage.value = _lastReceiveResult.value
            return
        }
        val burn = withContext(Dispatchers.IO) {
            val proofJson = JSONArray(packet.merkleProof).toString()
            val result = dao.ingestIncomingTransferAtomically(
                holderId = holder,
                voucherId = packet.voucherId,
                primaryNonce = packet.primaryNonce,
                replayCheckNonces = packet.leafNonces,
                amountInr = packet.amountInr,
                hopChain = updatedHops,
                merkleRoot = packet.merkleRoot,
                merkleProofJson = proofJson,
                issuerSignature = packet.signature,
                issuerPublicKeyPem = packet.signerPublicKeyPem,
                note = "Received ₹${packet.amountInr} via $channelLabel"
            )
            if (result is AtomicBurnResult.Success) {
                val transferObj = JSONObject()
                    .put("voucher_id", packet.voucherId)
                    .put("nonce", packet.primaryNonce)
                    .put("hop_chain", JSONArray(updatedHops))
                    .put("amount_inr", packet.amountInr)
                    .put("signer_public_key_pem", packet.signerPublicKeyPem)
                    .put("signature", packet.signature)
                val syncPayload = JSONObject()
                    .put("holder_id", holder)
                    .put("transfers", JSONArray().put(transferObj))
                dao.enqueueSyncItem(
                    PendingSyncItemEntity(
                        holderId = holder,
                        kind = "RECONCILE_TRANSFER",
                        payloadJson = syncPayload.toString()
                    )
                )
            }
            result
        }
        android.util.Log.i("OptiMint", "ingestDecodedTransferPacket amt=${packet.amountInr} result=$burn")

        if (burn is AtomicBurnResult.Success) {
            if (app.connectivityObserver.checkCurrentlyOnline()) {
                SyncWorker.enqueueImmediate(app)
            }
            val totalMs = decodeElapsedMs + (burn.elapsedNs / 1_000_000.0)
            _lastSettlementMs.value = totalMs
            _lastReceiveResult.value = "Received ₹${packet.amountInr}"
            _statusMessage.value = "Received ₹${packet.amountInr}".toUiSentenceCase()
            _lastPaymentReceipt.value = PaymentReceipt(
                transactionId = "OPT-${UUID.randomUUID().toString().take(8).uppercase()}",
                recipientName = packet.hopChain.firstOrNull() ?: "Sender",
                recipientHandle = channelLabel,
                amountInr = packet.amountInr,
                statusLabel = "Money received",
                timestampIso = Instant.now().toString().take(19).replace("T", " ")
            )
        } else if (burn is AtomicBurnResult.ReplayBlocked) {
            _lastSettlementMs.value = burn.elapsedNs / 1_000_000.0
            _lastReplayGuardResult.value = "Replay blocked (${burn.blockedReplayCount})"
            _lastReceiveResult.value = "Replay blocked: duplicate QR prevented".toUiSentenceCase()
            _statusMessage.value = _lastReceiveResult.value
        }
    }

    fun createDueBill(title: String, amountInr: Int, dueDate: String, billerTag: String) {
        if (title.isBlank() || amountInr <= 0 || dueDate.isBlank()) {
            _statusMessage.value = "Enter bill name, amount, and due date"
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val holder = _holderId.value
                val cleanTag = billerTag.trim().ifBlank { "Other" }
                val payload = JSONObject()
                    .put("holder_id", holder)
                    .put("title", title.trim())
                    .put("amount_inr", amountInr)
                    .put("due_date", dueDate.trim())
                    .put("biller_tag", cleanTag)

                val createdBill = withContext(Dispatchers.IO) {
                    var itemId = "bill-${UUID.randomUUID().toString().take(8)}"
                    var synced = false
                    if (app.connectivityObserver.checkCurrentlyOnline()) {
                        try {
                            val res = api.postCreateBill(_apiBaseUrl.value, payload)
                            if (res.isSuccessful) {
                                itemId = res.body.getJSONObject("bill").getString("item_id")
                                synced = true
                            }
                        } catch (_: Exception) {
                        }
                    }
                    if (!synced) {
                        dao.enqueueSyncItem(
                            PendingSyncItemEntity(
                                holderId = holder,
                                kind = "BILL_CREATE",
                                payloadJson = payload.toString()
                            )
                        )
                    }
                    val entity = DueBillEntity(
                        itemId = itemId,
                        holderId = holder,
                        title = title.trim(),
                        billerTag = cleanTag,
                        amountInr = amountInr,
                        dueDate = dueDate.trim(),
                        status = "Due",
                        autoPayEnabled = false,
                        watchNotified = true,
                        updatedAtIso = Instant.now().toString()
                    )
                    dao.upsertDueBills(listOf(entity))
                    entity
                }
                WatchNotificationHelper.postDueBillNotifications(app, listOf(createdBill))
                _statusMessage.value = "Added ${createdBill.title}"
            } catch (e: Exception) {
                _statusMessage.value = "Could not add bill: ${e.message}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun toggleBillAutoPay(bill: DueBillEntity, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.setBillAutoPay(bill.itemId, enabled)
            _statusMessage.value = if (enabled) {
                "Auto-pay enabled for ${bill.title}"
            } else {
                "Auto-pay paused for ${bill.title}"
            }
        }
    }

    fun modifyBillTerms(bill: DueBillEntity, newAmountInr: Int, newDueDate: String) {
        if (newAmountInr <= 0 || newDueDate.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.updateDueBillTerms(bill.itemId, newAmountInr, newDueDate.trim(), Instant.now().toString())
            _statusMessage.value = "Updated ${bill.title}"
        }
    }

    fun cancelRecurringBill(bill: DueBillEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteDueBill(bill.itemId)
            _statusMessage.value = "Removed ${bill.title}"
        }
    }

    /**
     * Never marks a bill as Paid unless the payment provider confirms it.
     * When offline/unconfirmed, marks as Pending provider and queues for sync.
     */
    fun payBillWithProviderConfirmation(bill: DueBillEntity, channel: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val holder = _holderId.value
                val available = withContext(Dispatchers.IO) { dao.countUnspentLeaves(holder) }
                if (available < bill.amountInr) {
                    _statusMessage.value = "Low vault balance: add ₹${bill.amountInr - available} to pay ${bill.title}"
                    return@launch
                }
                val payload = JSONObject()
                    .put("item_id", bill.itemId)
                    .put("holder_id", holder)
                    .put("channel", channel)

                val providerConfirmed = withContext(Dispatchers.IO) {
                    var confirmed = false
                    if (app.connectivityObserver.checkCurrentlyOnline()) {
                        try {
                            confirmed = api.postPayBill(_apiBaseUrl.value, payload).isSuccessful
                        } catch (_: Exception) {
                            confirmed = false
                        }
                    }
                    if (confirmed) {
                        val leaves = dao.getUnspentLeaves(holder, bill.amountInr)
                        if (leaves.size >= bill.amountInr) {
                            dao.markLeavesSpent(leaves.map { it.nonceHash })
                            dao.insertLedgerEntry(
                                LocalLedgerEntryEntity(
                                    holderId = holder,
                                    entryType = "BILL_PAY",
                                    deltaInr = -bill.amountInr,
                                    balanceAfterInr = dao.countUnspentLeaves(holder),
                                    hopChainJson = JSONArray(listOf(holder, channel)).toString(),
                                    note = "Paid ${bill.title}",
                                    timestampMs = System.currentTimeMillis()
                                )
                            )
                        }
                        dao.upsertDueBills(
                            listOf(
                                bill.copy(
                                    status = "Paid",
                                    paidChannel = channel,
                                    updatedAtIso = Instant.now().toString()
                                )
                            )
                        )
                    } else {
                        dao.enqueueSyncItem(
                            PendingSyncItemEntity(
                                holderId = holder,
                                kind = "BILL_PAY",
                                payloadJson = payload.toString()
                            )
                        )
                        dao.upsertDueBills(
                            listOf(
                                bill.copy(
                                    status = "Pending provider",
                                    paidChannel = channel,
                                    updatedAtIso = Instant.now().toString()
                                )
                            )
                        )
                    }
                    confirmed
                }
                if (providerConfirmed) {
                    _lastPaymentReceipt.value = PaymentReceipt(
                        transactionId = "BILL-${UUID.randomUUID().toString().take(8).uppercase()}",
                        recipientName = bill.title,
                        recipientHandle = bill.billerTag,
                        amountInr = bill.amountInr,
                        statusLabel = "Bill paid",
                        timestampIso = Instant.now().toString().take(19).replace("T", " ")
                    )
                } else {
                    _statusMessage.value = "Queued for payment provider confirmation; bill not marked paid yet"
                }
            } catch (e: Exception) {
                _statusMessage.value = "Payment error: ${e.message}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun runApprovedAutoPay(activity: FragmentActivity) {
        val state = uiState.value
        val eligible = state.dueBills.filter { it.status.equals("Due", ignoreCase = true) && it.autoPayEnabled }
        if (eligible.isEmpty()) {
            _statusMessage.value = "Enable automatic payment on at least one due bill"
            return
        }
        val totalNeeded = eligible.sumOf { it.amountInr }
        if (state.unspentLeafCount < totalNeeded) {
            _statusMessage.value = "Low vault balance: add ₹${totalNeeded - state.unspentLeafCount} first"
            return
        }
        authenticateWithBiometric(
            activity = activity,
            title = "Authorise automatic bill payments",
            subtitle = "Initiate ₹$totalNeeded for ${eligible.size} due bill(s) via payment provider",
            onAuthorized = {
                viewModelScope.launch {
                    eligible.forEach { bill -> payBillWithProviderConfirmation(bill, "DASHBOARD") }
                }
            }
        )
    }

    fun triggerSyncNow() {
        SyncWorker.enqueueImmediate(app)
        viewModelScope.launch {
            try {
                val snap = withContext(Dispatchers.IO) {
                    val s = api.fetchState(_apiBaseUrl.value, _holderId.value)
                    dao.upsertDueBills(s.dueBills)
                    s
                }
                WatchNotificationHelper.postDueBillNotifications(app, snap.dueBills)
                _statusMessage.value = "Synced with server"
            } catch (_: Exception) {
                _statusMessage.value = "Saved locally; will sync when online"
            }
        }
    }

    fun postWatchAlertsForDueBills() {
        val posted = WatchNotificationHelper.postDueBillNotifications(app, uiState.value.dueBills)
        _statusMessage.value = "Sent $posted bill reminder(s) to your watch"
    }

    fun confirmDashboardWeeklyPlan(activity: FragmentActivity) {
        val state = uiState.value
        val amount = state.dashboardWeeklyPlanAmountInr
        val option = state.dashboardWeeklyPlanOption ?: state.forecast.rankedOptions.first()
        if (amount <= 0) {
            _statusMessage.value = "No spare capital above your protected floor of ₹${state.metrics.protectedPrincipalFloorInr}"
            return
        }
        prefs.payoutPreference = "Weekly payout"
        _payoutPreference.value = "Weekly payout"
        investWithConsent(
            activity = activity,
            option = option,
            protectedFloor = state.metrics.protectedPrincipalFloorInr,
            proposedAmountInr = amount,
            liquidityPref = state.liquidityPreference,
            payoutPref = "Weekly payout"
        )
    }

    fun dismissDashboardWeeklyPlan() {
        _dashboardPlanDismissed.value = true
        _statusMessage.value = "Weekly capital-protected plan declined — principal remains untouched"
    }

    fun restoreDashboardWeeklyPlan() {
        _dashboardPlanDismissed.value = false
    }

    fun selectInvestmentOption(optionId: String) {
        _selectedInvestmentOptionId.value = optionId
    }

    fun selectInvestmentCategory(category: String) {
        when (category.lowercase()) {
            "gold" -> {
                _financialGoal.value = "Gold savings"
                _riskPreference.value = "Moderate risk"
                _investPreferenceQuery.value = "gold"
                _selectedInvestmentOptionId.value = "gold_jewellery_reserve"
            }
            "mutual" -> {
                _financialGoal.value = "Wealth growth"
                _riskPreference.value = "Moderate risk"
                _investPreferenceQuery.value = "mutual"
                _selectedInvestmentOptionId.value = "balanced_hybrid_fund"
            }
            "fixed" -> {
                _financialGoal.value = "Elder weekly capital shield"
                _riskPreference.value = "Lower risk"
                _investPreferenceQuery.value = "safe"
                _selectedInvestmentOptionId.value = "fixed_income_treasury"
            }
            else -> {
                _financialGoal.value = "Long term growth"
                _riskPreference.value = "Higher risk"
                _investPreferenceQuery.value = "growth"
                _selectedInvestmentOptionId.value = "equity_growth_fund"
            }
        }
    }

    fun updateInvestmentInputs(amountInr: Int, durationMonths: Int, goal: String, riskPref: String, query: String = _investPreferenceQuery.value) {
        _investmentAmountInr.value = maxOf(0, amountInr)
        _investmentDurationMonths.value = durationMonths.coerceIn(1, 60)
        _financialGoal.value = goal
        _riskPreference.value = riskPref
        _investPreferenceQuery.value = query
    }

    fun investWithConsent(
        activity: FragmentActivity,
        option: RankedInvestmentOption,
        protectedFloor: Int,
        proposedAmountInr: Int,
        liquidityPref: String,
        payoutPref: String
    ) {
        val state = uiState.value
        ElderSweepEngine.authenticateAndSignSweep(
            activity = activity,
            holderId = state.holderId,
            cachedBalanceInr = state.idleAnalysis.cachedBalanceInr,
            idleDays = state.idleAnalysis.idleDays,
            protectedPrincipalFloor = protectedFloor,
            proposedSweepInr = proposedAmountInr,
            liquidityPreference = liquidityPref,
            payoutPreference = payoutPref,
            onSigned = { signedJson ->
                viewModelScope.launch {
                    withContext(Dispatchers.IO) {
                        val leaves = dao.getUnspentLeaves(state.holderId, proposedAmountInr)
                        if (leaves.size >= proposedAmountInr) {
                            dao.markLeavesSpent(leaves.map { it.nonceHash })
                            dao.insertLedgerEntry(
                                LocalLedgerEntryEntity(
                                    holderId = state.holderId,
                                    entryType = "SWEEP",
                                    deltaInr = -proposedAmountInr,
                                    balanceAfterInr = dao.countUnspentLeaves(state.holderId),
                                    hopChainJson = "[]",
                                    note = "Invested in ${option.title}",
                                    timestampMs = System.currentTimeMillis()
                                )
                            )
                        }
                        var submitted = false
                        if (app.connectivityObserver.checkCurrentlyOnline()) {
                            try {
                                submitted = api.postSweepConsent(_apiBaseUrl.value, signedJson).isSuccessful
                            } catch (_: Exception) {
                            }
                        }
                        if (!submitted) {
                            dao.enqueueSyncItem(
                                PendingSyncItemEntity(
                                    holderId = state.holderId,
                                    kind = "SWEEP_CONSENT",
                                    payloadJson = signedJson.toString()
                                )
                            )
                        }
                        val cur = dao.getMetrics(state.holderId) ?: HolderMetricsEntity(state.holderId)
                        dao.upsertMetrics(
                            cur.copy(
                                protectedPrincipalFloorInr = protectedFloor,
                                totalSweptSimulatedInr = cur.totalSweptSimulatedInr + proposedAmountInr
                            )
                        )
                    }
                    _lastPaymentReceipt.value = PaymentReceipt(
                        transactionId = "INV-${UUID.randomUUID().toString().take(8).uppercase()}",
                        recipientName = option.title,
                        recipientHandle = option.riskTier,
                        amountInr = proposedAmountInr,
                        statusLabel = "Investment confirmed",
                        timestampIso = Instant.now().toString().take(19).replace("T", " ")
                    )
                }
            },
            onError = { err -> _statusMessage.value = err }
        )
    }

    fun selectLanguage(language: LanguageOption) {
        prefs.selectedLanguageCode = language.bcp47
        _selectedLanguage.value = language
    }

    fun setWatchAudioEnabled(enabled: Boolean) {
        _useWatchAudio.value = enabled
    }

    fun openVoiceChat() {
        _isVoiceChatOpen.value = true
    }

    fun stopVoiceListening() {
        voiceManager.stopListening()
        _isVoiceListening.value = false
        _activePartialTranscript.value = ""
    }

    fun closeVoiceChat() {
        voiceManager.stopListening()
        _isVoiceChatOpen.value = false
        _isVoiceListening.value = false
        _isVoiceProcessing.value = false
        _activePartialTranscript.value = ""
    }

    fun startVoiceCommand(
        onNavigateTab: (Int) -> Unit,
        onRequestPermissions: ((Array<String>) -> Unit)? = null,
        onFallbackIntent: ((Intent) -> Unit)? = null
    ) {
        _isVoiceChatOpen.value = true
        _isVoiceListening.value = true
        _isVoiceProcessing.value = false
        _activePartialTranscript.value = ""
        voiceManager.startListening(
            language = _selectedLanguage.value,
            useWatchSpeaker = _useWatchAudio.value,
            onStatus = { status ->
                _voiceStatus.value = status
                if (status.contains("Translating", ignoreCase = true) || status.contains("processing", ignoreCase = true)) {
                    _isVoiceListening.value = false
                    _isVoiceProcessing.value = true
                } else if (!status.contains("Listening", ignoreCase = true)) {
                    _isVoiceListening.value = false
                }
            },
            onPartialResult = { partial ->
                _isVoiceChatOpen.value = true
                _activePartialTranscript.value = partial
            },
            onPermissionRequired = { perms ->
                _isVoiceListening.value = false
                onRequestPermissions?.invoke(perms)
            },
            onFallbackIntent = { intent ->
                _isVoiceListening.value = false
                onFallbackIntent?.invoke(intent)
            },
            onResult = { outcome ->
                handleVoiceOutcome(outcome, onNavigateTab, userAlreadyLogged = false)
            }
        )
    }

    fun submitFallbackVoiceTranscript(transcript: String, onNavigateTab: (Int) -> Unit) {
        if (transcript.isBlank()) return
        val clean = transcript.trim()
        val lang = _selectedLanguage.value
        _isVoiceChatOpen.value = true
        _isVoiceListening.value = false
        _isVoiceProcessing.value = true
        _activePartialTranscript.value = ""
        _voiceChatMessages.value = _voiceChatMessages.value + VoiceChatMessage(
            isUser = true,
            text = clean,
            languageLabel = lang.nativeLabel
        )
        _voiceStatus.value = "Translating ${lang.displayName}...".toUiSentenceCase()
        voiceManager.processTextInLanguage(clean, lang, _useWatchAudio.value) { outcome ->
            handleVoiceOutcome(outcome, onNavigateTab, userAlreadyLogged = true)
        }
    }

    fun submitTypedVoicePhrase(text: String, onNavigateTab: (Int) -> Unit) {
        if (text.isBlank()) return
        val clean = text.trim()
        val lang = _selectedLanguage.value
        _isVoiceChatOpen.value = true
        _isVoiceListening.value = false
        _isVoiceProcessing.value = true
        _activePartialTranscript.value = ""
        _voiceChatMessages.value = _voiceChatMessages.value + VoiceChatMessage(
            isUser = true,
            text = clean,
            languageLabel = lang.nativeLabel
        )
        _voiceStatus.value = "Translating ${lang.displayName}...".toUiSentenceCase()
        voiceManager.processTextInLanguage(clean, lang, _useWatchAudio.value) { outcome ->
            handleVoiceOutcome(outcome, onNavigateTab, userAlreadyLogged = true)
        }
    }

    fun confirmPendingVoiceOperation(onNavigateTab: (Int) -> Unit) {
        val lang = _selectedLanguage.value
        _isVoiceProcessing.value = true
        _voiceChatMessages.value = _voiceChatMessages.value.map { it.copy(hasPendingConfirmation = false) } +
            VoiceChatMessage(isUser = true, text = "Proceed", languageLabel = lang.nativeLabel)
        voiceManager.confirmPendingByTap(_useWatchAudio.value) { outcome ->
            handleVoiceOutcome(outcome, onNavigateTab, userAlreadyLogged = true)
        }
    }

    fun cancelPendingVoiceOperation(onNavigateTab: (Int) -> Unit) {
        val lang = _selectedLanguage.value
        _isVoiceProcessing.value = true
        _voiceChatMessages.value = _voiceChatMessages.value.map { it.copy(hasPendingConfirmation = false) } +
            VoiceChatMessage(isUser = true, text = "Cancel", languageLabel = lang.nativeLabel)
        voiceManager.cancelPendingByTap(_useWatchAudio.value) { outcome ->
            handleVoiceOutcome(outcome, onNavigateTab, userAlreadyLogged = true)
        }
    }

    private fun handleVoiceOutcome(
        outcome: VoiceCommandOutcome,
        onNavigateTab: (Int) -> Unit,
        userAlreadyLogged: Boolean = false
    ) {
        _lastVoiceOutcome.value = outcome
        _voiceStatus.value = outcome.replyText
        _statusMessage.value = outcome.replyText
        _isVoiceListening.value = false
        _isVoiceProcessing.value = false
        _activePartialTranscript.value = ""
        _isVoiceChatOpen.value = true
        _hasPendingVoiceOperation.value = outcome.awaitsConfirmation

        SUPPORTED_LANGUAGES.firstOrNull { it.bcp47 == outcome.detectedLanguage }?.let {
            prefs.selectedLanguageCode = it.bcp47
            _selectedLanguage.value = it
        }

        val resolvedTargetTab: Int? = when {
            outcome.awaitsConfirmation -> {
                if (outcome.action == "INVEST_IDLE_SURPLUS") {
                    _riskPreference.value = outcome.riskPreference
                    outcome.amountInr?.takeIf { it > 0 }?.let { _investmentAmountInr.value = it }
                    outcome.durationMonths?.let { _investmentDurationMonths.value = it }
                    if (outcome.financialGoal.isNotBlank()) _financialGoal.value = outcome.financialGoal
                    _investPreferenceQuery.value = outcome.englishTranscript
                    outcome.configuredPlan?.let { _selectedInvestmentOptionId.value = it.id }
                    2
                } else {
                    null
                }
            }
            outcome.action == "OPTIBEAM_SEND" -> {
                _transportMode.value = P2PTransportMode.OPTIBEAM_OPTICAL
                _activeTransferAmountInr.value = outcome.amountInr ?: 0
                _optiBeamFrames.value = outcome.optiBeamFrames
                _voiceNavSubMode.value = 1
                1
            }
            outcome.action == "BLE_SEND" -> {
                _transportMode.value = P2PTransportMode.BLE_GATT
                _optiBeamFrames.value = emptyList()
                outcome.blePacket?.let { packet ->
                    bleTransport.startSenderGattBroadcast(packet) { msg ->
                        _bleTelemetry.value = _bleTelemetry.value.copy(status = msg)
                    }
                }
                _voiceNavSubMode.value = 1
                1
            }
            outcome.action == "OPEN_RECEIVE_SCANNER" -> {
                if (outcome.actionRoute.endsWith(":BLE")) {
                    _transportMode.value = P2PTransportMode.BLE_GATT
                    startBleReceiveScan()
                } else {
                    _transportMode.value = P2PTransportMode.OPTIBEAM_OPTICAL
                }
                _voiceNavSubMode.value = 0
                1
            }
            outcome.action in setOf("LIST_DUE_BILLS", "CREATE_BILL", "PAY_BILL") || outcome.actionRoute == "OPEN_AUTOPAY" -> {
                3
            }
            outcome.action == "INVEST_CONFIRMED_EXECUTE" -> {
                _riskPreference.value = outcome.riskPreference
                outcome.amountInr?.takeIf { it > 0 }?.let { _investmentAmountInr.value = it }
                outcome.durationMonths?.let { _investmentDurationMonths.value = it }
                if (outcome.financialGoal.isNotBlank()) _financialGoal.value = outcome.financialGoal
                _investPreferenceQuery.value = outcome.englishTranscript
                outcome.configuredPlan?.let { _selectedInvestmentOptionId.value = it.id }
                outcome.pendingSweepSurplusInr?.takeIf { it > 0 }?.let { surplus ->
                    _pendingVoiceSweepRequest.value = PendingVoiceSweepRequest(
                        amountInr = surplus,
                        floorInr = outcome.pendingFloorInr ?: 0,
                        liquidityPreference = outcome.liquidityPreference.ifBlank { prefs.liquidityPreference },
                        payoutPreference = outcome.payoutPreference.ifBlank { prefs.payoutPreference },
                        selectedOption = outcome.configuredPlan
                    )
                }
                2
            }
            outcome.action == "ANSWER_FINANCIAL_QUESTION" -> {
                if (outcome.configuredPlan != null) {
                    _riskPreference.value = outcome.riskPreference
                    outcome.amountInr?.takeIf { it > 0 }?.let { _investmentAmountInr.value = it }
                    outcome.durationMonths?.let { _investmentDurationMonths.value = it }
                    if (outcome.financialGoal.isNotBlank()) _financialGoal.value = outcome.financialGoal
                    _investPreferenceQuery.value = outcome.englishTranscript
                    outcome.configuredPlan?.let { _selectedInvestmentOptionId.value = it.id }
                    2
                } else {
                    null
                }
            }
            outcome.action == "SYNC_NOW" -> {
                triggerSyncNow()
                null
            }
            else -> null
        }

        val currentMessages = _voiceChatMessages.value
            .map { it.copy(hasPendingConfirmation = false) }
            .toMutableList()
        if (!userAlreadyLogged) {
            currentMessages.add(
                VoiceChatMessage(
                    isUser = true,
                    text = outcome.spokenTranscript,
                    languageLabel = outcome.languageLabel
                )
            )
        }
        currentMessages.add(
            VoiceChatMessage(
                isUser = false,
                text = outcome.replyText,
                languageLabel = outcome.languageLabel,
                action = outcome.action,
                targetTab = resolvedTargetTab,
                hasPendingConfirmation = outcome.awaitsConfirmation
            )
        )
        _voiceChatMessages.value = currentMessages
    }

    private fun authenticateWithBiometric(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onAuthorized: () -> Unit
    ) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(activity).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            _statusMessage.value = "Enable a device PIN or fingerprint in device settings"
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onAuthorized()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    _statusMessage.value = "Cancelled: $errString"
                }
            }
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(authenticators)
                .build()
        )
    }

    override fun onCleared() {
        bleTransport.stopSender()
        bleTransport.stopReceiver()
        voiceManager.shutdown()
        super.onCleared()
    }
}
