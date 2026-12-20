package com.optimint.sandbox.voice

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LanguageOption(
    val displayName: String,
    val nativeLabel: String,
    val bcp47: String
)

val SUPPORTED_LANGUAGES = listOf(
    LanguageOption("English", "English", "en-IN"),
    LanguageOption("Tamil", "தமிழ்", "ta-IN"),
    LanguageOption("Telugu", "తెలుగు", "te-IN"),
    LanguageOption("Malayalam", "മലയാളം", "ml-IN"),
    LanguageOption("Kannada", "ಕನ್ನಡ", "kn-IN"),
    LanguageOption("Hindi", "हिन्दी", "hi-IN")
)

val ALL_TOOL_ACTIONS = listOf(
    "ANSWER_FINANCIAL_QUESTION",
    "CHECK_BALANCE",
    "MINT_VAULT_CASH",
    "OPTIBEAM_SEND",
    "BLE_SEND",
    "OPEN_RECEIVE_SCANNER",
    "CREATE_BILL",
    "LIST_DUE_BILLS",
    "PAY_BILL",
    "SET_PRINCIPAL_FLOOR",
    "INVEST_IDLE_SURPLUS",
    "SYNC_NOW",
    "TEST_REPLAY_GUARD",
    "CONFIRM_PENDING",
    "CANCEL_PENDING",
    "CLARIFY"
)

data class DueBillSummary(
    val itemId: String,
    val title: String,
    val amountInr: Int,
    val dueDate: String,
    val billerTag: String
)

data class VoiceContextSnapshot(
    val activeLeafBalanceInr: Int,
    val protectedPrincipalFloorInr: Int,
    val investableSurplusInr: Int,
    val dueBills: List<DueBillSummary> = emptyList(),
    val liquidityPreference: String = "Instant withdrawal",
    val payoutPreference: String = "Quarterly payout",
    val maxHopLimit: Int = 5,
    val isOnline: Boolean = false,
    val pendingOperationSummary: String = ""
)

data class ExecutionFacts(
    val action: String,
    val balanceInr: Int,
    val floorInr: Int,
    val surplusInr: Int,
    val amountInr: Int? = null,
    val billTitle: String = "",
    val dueCount: Int = 0,
    val dueSummaryList: String = "",
    val blockedReplayCount: Int = 0,
    val syncedCount: Int = 0,
    val pendingCount: Int = 0,
    val errorDetail: String = "",
    val requiresBiometric: Boolean = false
)

data class VoiceTabStrings(
    val headerTitle: String,
    val listeningLabel: String,
    val processingLabel: String,
    val speakingNowLabel: String,
    val performingActionLabel: String,
    val mobileLabel: String,
    val watchLabel: String,
    val welcomePrompt: String,
    val typeHint: String,
    val proceedLabel: String,
    val cancelLabel: String,
    val openPaymentsLabel: String,
    val openInvestmentsLabel: String,
    val openVaultLabel: String,
    val openDefaultLabel: String
)

data class VoiceNluResult(
    val originalTranscript: String,
    val cleanedTranscript: String,
    val englishTranscript: String,
    val userNativeTranscript: String = "",
    val action: String,
    val detectedLanguage: String,
    val amountInr: Int? = null,
    val hopLabel: String = "",
    val transport: String = "OPTICAL",
    val channel: String = "WATCH",
    val itemId: String = "",
    val targetLabel: String = "",
    val title: String = "",
    val dueDate: String = "",
    val billerTag: String = "",
    val protectedFloorInr: Int? = null,
    val liquidityPreference: String = "",
    val payoutPreference: String = "",
    val durationMonths: Int? = null,
    val financialGoal: String = "",
    val riskPreference: String = "Lower risk",
    val missingField: String = "",
    val nativeReply: String = "",
    val usedCloudNlu: Boolean = false
) {
    val intent: String get() = action
}

class VoiceNluClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun stripWakeWords(rawTranscript: String): String {
        var cleaned = rawTranscript.trim()
        val wakeRegex = Regex(
            "(?:^|\\s)(?:hey\\s+|hi\\s+|ok\\s+)?(?:leo|லியோ|लियो|లియో|ലിയോ|ಲಿಯೋ)(?:[,:;.!?\\s]+|$)",
            RegexOption.IGNORE_CASE
        )
        var prev: String
        do {
            prev = cleaned
            cleaned = wakeRegex.replace(cleaned, " ").trim()
        } while (cleaned != prev)
        return cleaned.replace(Regex("\\s+"), " ").trim()
    }

    fun interpretMultilingualVoice(
        transcript: String,
        language: LanguageOption,
        context: VoiceContextSnapshot,
        nluEndpoint: String,
        nluToken: String
    ): VoiceNluResult {
        val cleaned = stripWakeWords(transcript).ifBlank { transcript.trim() }
        if (nluEndpoint.isNotBlank() && nluToken.isNotBlank()) {
            try {
                val cloud = callNluService(transcript, cleaned, language, context, nluEndpoint, nluToken)
                if (cloud != null) return cloud
            } catch (_: Exception) {
                // Fall back seamlessly to the offline multilingual parser in Airplane Mode.
            }
        }
        return parseOfflineMultilingual(transcript, cleaned, context, language)
    }

    fun buildGenerateContentRequestBody(
        cleanedUtterance: String,
        language: LanguageOption,
        context: VoiceContextSnapshot
    ): JSONObject {
        val dueBillsArray = JSONArray()
        context.dueBills.forEach { b ->
            dueBillsArray.put(
                JSONObject()
                    .put("item_id", b.itemId)
                    .put("title", b.title)
                    .put("amount_inr", b.amountInr)
                    .put("due_date", b.dueDate)
                    .put("biller_tag", b.billerTag)
            )
        }

        val surplusWeeklyShield = kotlin.math.max(1, ((context.investableSurplusInr * 0.084f) / 52f).toInt())
        val surplusMonthlyShield = kotlin.math.max(1, ((context.investableSurplusInr * 0.084f) / 12f).toInt())
        val liveContextJson = JSONObject()
            .put("active_leaf_balance_inr", context.activeLeafBalanceInr)
            .put("protected_principal_floor_inr", context.protectedPrincipalFloorInr)
            .put("investable_surplus_inr", context.investableSurplusInr)
            .put("weekly_capital_shield_rate_pct", 8.4)
            .put("weekly_capital_shield_weekly_return_inr", if (context.investableSurplusInr > 0) surplusWeeklyShield else 0)
            .put("weekly_capital_shield_monthly_return_inr", if (context.investableSurplusInr > 0) surplusMonthlyShield else 0)
            .put("gold_jewellery_estimated_annual_pct", 9.2)
            .put("balanced_mutual_fund_annual_pct", 10.4)
            .put("equity_growth_annual_pct", 13.8)
            .put("due_bills", dueBillsArray)
            .put("liquidity_preference", context.liquidityPreference)
            .put("payout_preference", context.payoutPreference)
            .put("max_hop_limit", context.maxHopLimit)
            .put("is_online", context.isOnline)
            .put("pending_operation", context.pendingOperationSummary)

        val instruction = """
            You are the Optimint voice assistant and router. Understand ANY spoken command or question in Tamil script, Tanglish, Hindi, Hinglish, Telugu, Malayalam, Kannada, or English.
            Selected UI language hint: ${language.displayName} (${language.bcp47}).
            Live wallet & investment context snapshot:
            $liveContextJson

            Choose exactly one action from:
            - ANSWER_FINANCIAL_QUESTION: When the user asks ANY general question, what-if calculation, monthly/weekly return estimate (for example: "ennoda amount a jewel la invest pannuna evalo enaku monthly kedaikum", "how much weekly return if I invest ₹5000", "compare gold vs weekly plan", "how is elder capital protected?", or ANY custom query not requesting an immediate write transaction). If the user refers to "my amount" / "ennoda amount" / "mera paisa" without naming a rupee figure, ALWAYS calculate using investable_surplus_inr (or active_leaf_balance_inr if surplus is 0) from liveContextJson — compute weekly = round(amount * rate / 52), monthly = round(amount * rate / 12), yearly = round(amount * rate), state exact ₹ figures, note principal protection vs market-linked risk clearly, and write the complete answer in spoken_reply in detected_language's native script.
            - CHECK_BALANCE: inspect active balance, protected principal floor, and investable surplus.
            - MINT_VAULT_CASH: load integer amount_inr (1..50000) into the vault.
            - OPTIBEAM_SEND: send integer amount_inr via optical 8x8 color transfer (optional hop_label, max 5 hops).
            - BLE_SEND: send integer amount_inr via Bluetooth low energy nearby transfer (optional hop_label).
            - OPEN_RECEIVE_SCANNER: open CameraX optical scanner (transport="OPTICAL") or BLE receiver (transport="BLE").
            - CREATE_BILL: add a due bill with native-script title, integer amount_inr, optional due_date (YYYY-MM-DD) and biller_tag.
            - LIST_DUE_BILLS: list unpaid due bills from context.
            - PAY_BILL: pay a due bill matching item_id or target_label using channel "WATCH" or "OPTIBEAM_OFFLINE".
            - SET_PRINCIPAL_FLOOR: update protected_floor_inr (>= 0) so principal stays untouched.
            - INVEST_IDLE_SURPLUS: stage idle surplus = max(0, balance - protected_floor) for capital preservation (weekly payout default, principal never decreases) after user confirmation; extract optional liquidity_preference, payout_preference, duration_months, risk_preference, financial_goal.
            - SYNC_NOW: flush queued transfers, bills, and sweep consents to server and refresh state.
            - TEST_REPLAY_GUARD: attempt re-burning the latest spent nonce to verify duplicate blocking.
            - CONFIRM_PENDING: ONLY when pending_operation is non-empty and user agrees/confirms (e.g., "proceed", "yes", "ok", "confirm", "invest", "சரி", "ஆமாம்", "தொடரவும்", "பண்ணு", "हाँ", "आगे बढ़ो", "అవును", "ശരി", "ಸರಿ").
            - CANCEL_PENDING: when pending_operation is non-empty and user cancels/declines ("cancel", "no", "stop", "வேண்டாம்", "नहीं", "వద్దు", "വേണ്ട", "ಬೇಡ").
            - CLARIFY: ONLY if required amount_inr or protected_floor_inr is missing for sending/minting/floor, ask one short follow-up question in detected_language.

            Rules:
            1. Set detected_language to one of ta-IN, hi-IN, te-IN, ml-IN, kn-IN, en-IN matching the speaker (use ta-IN for Tanglish or phonetic Tamil words, hi-IN for Hinglish, en-IN for pure English).
            2. ALWAYS fill user_native_transcript with what the speaker said written naturally in the native script of detected_language (Tamil தமிழ் for ta-IN, Devanagari हिन्दी for hi-IN, Telugu తెలుగు for te-IN, Malayalam മലയാളം for ml-IN, Kannada ಕನ್ನಡ for kn-IN, or English for en-IN) — even if speech recognition transcribed Tamil/Hindi speech into Romanized/English phonetics!
            3. Match native/transliterated bill names against due_bills when paying a bill (e.g., minsaaram/current/bijli -> Electricity bill, thanni/pani -> Water bill).
            4. Write spoken_reply purely in the native script of detected_language (Tamil தமிழ் for ta-IN, Devanagari हिन्दी for hi-IN, Telugu తెలుగు for te-IN, Malayalam മലയാളം for ml-IN, Kannada ಕನ್ನಡ for kn-IN, English for en-IN; never Romanized Tanglish/Hinglish), sentence case, no emojis, never mention technical terms or internal service names.
            5. When citing live amounts or counts in spoken_reply, you may use exact placeholders {balance}, {floor}, {surplus}, {amount}, {bill_title}, {count}, {replays} which will be filled from the executed Room/server result.

            Spoken utterance: "$cleanedUtterance"
        """.trimIndent()

        val schema = JSONObject()
            .put("type", "OBJECT")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "action",
                        JSONObject()
                            .put("type", "STRING")
                            .put("enum", JSONArray(ALL_TOOL_ACTIONS))
                    )
                    .put(
                        "detected_language",
                        JSONObject()
                            .put("type", "STRING")
                            .put("enum", JSONArray(listOf("ta-IN", "hi-IN", "te-IN", "ml-IN", "kn-IN", "en-IN")))
                    )
                    .put("english_transcript", JSONObject().put("type", "STRING"))
                    .put("user_native_transcript", JSONObject().put("type", "STRING"))
                    .put("amount_inr", JSONObject().put("type", "INTEGER").put("nullable", true))
                    .put("hop_label", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("transport", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("channel", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("item_id", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("target_label", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("title", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("due_date", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("biller_tag", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("protected_floor_inr", JSONObject().put("type", "INTEGER").put("nullable", true))
                    .put("liquidity_preference", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("payout_preference", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("duration_months", JSONObject().put("type", "INTEGER").put("nullable", true))
                    .put("financial_goal", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("risk_preference", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("missing_field", JSONObject().put("type", "STRING").put("nullable", true))
                    .put("spoken_reply", JSONObject().put("type", "STRING"))
            )
            .put("required", JSONArray(listOf("action", "detected_language", "english_transcript", "user_native_transcript", "spoken_reply")))

        return JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", instruction))
                    )
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema)
                    .put("temperature", 0.1)
            )
    }

    private fun callNluService(
        originalTranscript: String,
        cleanedUtterance: String,
        language: LanguageOption,
        context: VoiceContextSnapshot,
        endpoint: String,
        token: String
    ): VoiceNluResult? {
        val bodyJson = buildGenerateContentRequestBody(cleanedUtterance, language, context)
        val sep = if (endpoint.contains("?")) "&" else "?"
        val url = "$endpoint${sep}key=$token"
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody(jsonMedia))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            val root = JSONObject(raw)
            val textOut = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?: return null
            return parseNluResponseJson(textOut, originalTranscript, cleanedUtterance, language, usedCloudNlu = true)
        }
    }

    fun parseNluResponseJson(
        rawModelText: String,
        originalTranscript: String,
        cleanedTranscript: String,
        fallbackLanguage: LanguageOption,
        usedCloudNlu: Boolean
    ): VoiceNluResult {
        val cleanJson = rawModelText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val parsed = JSONObject(cleanJson)

        val rawAction = parsed.optString("action", "CLARIFY").uppercase(Locale.ROOT)
        val action = if (rawAction in ALL_TOOL_ACTIONS) rawAction else "CLARIFY"
        val detectedLang = normalizeBcp47(
            parsed.optString("detected_language", fallbackLanguage.bcp47),
            fallbackLanguage.bcp47
        )

        fun optNullableInt(key: String): Int? =
            if (parsed.isNull(key)) null else parsed.optInt(key).takeIf { it >= 0 }

        fun optStr(key: String): String =
            if (parsed.isNull(key)) "" else parsed.optString(key, "").trim()

        val amount = optNullableInt("amount_inr")?.takeIf { it > 0 }
        val floor = optNullableInt("protected_floor_inr")
        val duration = optNullableInt("duration_months")?.takeIf { it > 0 }
        val rawRisk = optStr("risk_preference")
        val normalizedRisk = when {
            rawRisk.contains("high", ignoreCase = true) -> "Higher risk"
            rawRisk.contains("mod", ignoreCase = true) -> "Moderate risk"
            else -> "Lower risk"
        }

        val effectiveAction = when {
            action in setOf("MINT_VAULT_CASH", "OPTIBEAM_SEND", "BLE_SEND", "CREATE_BILL") && amount == null -> "CLARIFY"
            action == "SET_PRINCIPAL_FLOOR" && floor == null -> "CLARIFY"
            else -> action
        }

        val missingField = when {
            effectiveAction == "CLARIFY" && action != "CLARIFY" && action == "SET_PRINCIPAL_FLOOR" -> "protected_floor_inr"
            effectiveAction == "CLARIFY" && action != "CLARIFY" -> "amount_inr"
            else -> optStr("missing_field")
        }

        val reply = optStr("spoken_reply").ifBlank {
            localizedClarifyQuestion(detectedLang, missingField)
        }

        return VoiceNluResult(
            originalTranscript = originalTranscript,
            cleanedTranscript = cleanedTranscript,
            englishTranscript = optStr("english_transcript").ifBlank { cleanedTranscript },
            userNativeTranscript = optStr("user_native_transcript").ifBlank { originalTranscript },
            action = effectiveAction,
            detectedLanguage = detectedLang,
            amountInr = amount,
            hopLabel = optStr("hop_label"),
            transport = optStr("transport").uppercase(Locale.ROOT).ifBlank {
                if (effectiveAction == "BLE_SEND") "BLE" else "OPTICAL"
            },
            channel = optStr("channel").uppercase(Locale.ROOT).ifBlank { "WATCH" },
            itemId = optStr("item_id"),
            targetLabel = optStr("target_label"),
            title = optStr("title"),
            dueDate = optStr("due_date"),
            billerTag = optStr("biller_tag"),
            protectedFloorInr = floor,
            liquidityPreference = optStr("liquidity_preference"),
            payoutPreference = optStr("payout_preference"),
            durationMonths = duration,
            financialGoal = optStr("financial_goal"),
            riskPreference = normalizedRisk,
            missingField = missingField,
            nativeReply = reply,
            usedCloudNlu = usedCloudNlu
        )
    }

    fun parseOfflineMultilingual(
        originalTranscript: String,
        cleanedTranscript: String = stripWakeWords(originalTranscript),
        context: VoiceContextSnapshot,
        fallbackLanguage: LanguageOption = SUPPORTED_LANGUAGES.first()
    ): VoiceNluResult {
        val text = cleanedTranscript.ifBlank { originalTranscript.trim() }
        val normalizedDigits = normalizeUnicodeDigits(text)
        val norm = normalizedDigits.lowercase(Locale.ROOT)
        val detectedLang = detectLanguageBcp47(text, fallbackLanguage.bcp47)
        val durationMonths = extractDurationMonths(norm)
        val normWithoutDuration = stripDurationPhrases(norm)
        val extractedAmount = extractRupeeAmount(normWithoutDuration)
        val riskPref = when {
            containsAny(norm, listOf("high risk", "higher risk", "aggressive", "equity growth", "அதிக ரிஸ்க்", "ज्यादा जोखिम")) -> "Higher risk"
            containsAny(norm, listOf("moderate risk", "balanced", "gold", "jewel", "mutual fund", "நடுத்தர", "தங்கம்", "सोना")) -> "Moderate risk"
            else -> "Lower risk"
        }

        val hopMatch = Regex("(?:hop|to|recipient|via)\\s+([a-zA-Z0-9_\\-]+)").find(norm)
        val hopLabel = hopMatch?.groupValues?.get(1).orEmpty()

        val liquidity = when {
            containsAny(norm, listOf("instant", "anytime", "udane", "உடனே", "तुरंत", "t+0")) -> "Instant withdrawal"
            containsAny(norm, listOf("7 day", "weekly", "week", "வாரம்")) -> "7-day notice"
            containsAny(norm, listOf("monthly", "month", "மாத")) -> "Monthly lock-in"
            else -> ""
        }
        val payout = when {
            containsAny(norm, listOf("monthly", "மாத", "मासिक")) -> "Monthly payout"
            containsAny(norm, listOf("reinvest", "compound", "வளர்ச்சி")) -> "Compound at maturity"
            containsAny(norm, listOf("quarter", "காலாண்டு", "तिमाही")) -> "Quarterly payout"
            else -> ""
        }

        val hasBillNoun = containsAny(
            norm,
            listOf(
                "bill", "bills", "due", "dues", "electricity", "current", "water", "mobile",
                "recharge", "internet", "wifi", "broadband", "loan", "emi", "gas", "rent",
                "பில்", "பில்கள்", "மின்சார", "மின்சாரம்", "கரண்ட்", "தண்ணீர்", "ரீசார்ஜ்",
                "இன்டர்நெட்", "கடன்", "நிலுவை", "minsaaram", "thanni",
                "बिल", "बिजली", "पानी", "इंटरनेट", "रिचार्ज", "कर्ज", "bijli", "pani",
                "బిల్", "కరెంట్", "నీరు", "బిల్లు", "ബിൽ", "വൈദ്യുതി", "വെള്ളം", "ಬಿಲ್", "ವಿದ್ಯುತ್", "ನೀರು"
            )
        )

        val isInquiryQuestion = containsAny(
            norm,
            listOf(
                "evalo", "evlo", "ethana", "kedaikum", "kidaikum", "kidaikkum", "varum",
                "milaga", "milega", "kitna milega", "pannuna", "pannina", "pottal", "potta",
                "how much", "what return", "monthly return", "weekly return", "if i invest",
                "what if", "compare", "explain", "difference", "?",
                "எவ்வளவு", "கிடைக்கும்", "வரும்", "முதலீடு செய்தால்", "போட்டால்",
                "कितना मिलेगा", "मिलेगा", "निवेश करें तो", "ఎంత వస్తుంది", "എത്ര കിട്ടും", "ಎಷ್ಟು ಸಿಗುತ್ತದೆ"
            )
        )
        val hasAssetOrReturnTopic = containsAny(
            norm,
            listOf(
                "invest", "jewel", "jewellery", "jewelry", "gold", "mutual", "sip", "fixed",
                "shield", "weekly", "monthly", "return", "profit", "interest", "capital",
                "yield", "plan", "thangam", "தங்கம்", "நகை", "முதலீடு", "வருமானம்", "வட்டி",
                "निवेश", "सोना", "ब्याज", "लाभ", "పెట్టుబడి", "బంగారం", "നിക്ഷേപം", "സ്വർണം", "ಹೂಡಿಕೆ", "ಚಿನ್ನ"
            )
        )
        val isOpenEndedQuestion = containsAny(
            norm,
            listOf(
                "?", "what ", "how ", "why ", "when ", "which ", "tell me", "can i", "should i",
                "enna ", "epdi ", "yen ", "sollu", "kya ", "kaise ", "kyu ", "batao",
                "என்ன", "எப்படி", "ஏன்", "சொல்லு", "क्या", "कैसे", "बताओ"
            )
        )

        val action: String
        var missingField = ""

        when {
            context.pendingOperationSummary.isNotBlank() && containsAny(
                norm,
                listOf(
                    "proceed", "confirm", "yes", "go ahead", "do it", "apply", "execute",
                    "சரி", "ஆமாம்", "தொடரவும்", "பண்ணு", "செய்", "செய்யவும்", "pannu", "pannunga",
                    "हाँ", "आगे", "करो", "అవును", "ముందుకు", "ശരി", "സമ്മതം", "ಸರಿ", "ಮುಂದುವರಿಸಿ"
                )
            ) && extractedAmount == null -> {
                action = "CONFIRM_PENDING"
            }

            context.pendingOperationSummary.isNotBlank() && containsAny(
                norm,
                listOf(
                    "cancel", "stop", "no", "reject", "abort", "drop",
                    "வேண்டாம்", "நிறுத்து", "नहीं", "रद्द", "వద్దు", "വേണ്ട", "ಬೇಡ"
                )
            ) -> {
                action = "CANCEL_PENDING"
            }

            containsAny(
                norm,
                listOf("replay", "double spend", "duplicate", "screenshot", "replay guard", "நகல்", "மறுமுறை", "रीप्ले", "डुप्लिकेट")
            ) -> {
                action = "TEST_REPLAY_GUARD"
            }

            containsAny(
                norm,
                listOf("sync", "reconnect", "upload", "flush", "சிங்க்", "ஒத்திசை", "सिंक", "अपलोड")
            ) -> {
                action = "SYNC_NOW"
            }

            isInquiryQuestion && hasAssetOrReturnTopic -> {
                action = "ANSWER_FINANCIAL_QUESTION"
            }

            containsAny(
                norm,
                listOf(
                    "principal floor", "set floor", "protect floor", "floor", "minimum keep",
                    "untouched", "பாதுகாக்க", "அசல்", "வரம்பு", "सुरक्षा", "फ्लोर", "मूलधन", "rakho"
                )
            ) && !isOpenEndedQuestion -> {
                if (extractedAmount == null) {
                    action = "CLARIFY"
                    missingField = "protected_floor_inr"
                } else {
                    action = "SET_PRINCIPAL_FLOOR"
                }
            }

            containsAny(
                norm,
                listOf(
                    "invest", "sweep", "surplus", "idle", "sovereign", "capital", "return", "fixed income", "gold", "jewel", "mutual",
                    "முதலீடு", "சேமிப்பு", "தங்கம்", "நகை", "உபரி", "நஷ்டம் இல்லா", "வருமானம்", "निवेश", "बचत", "सोना", "nivesh", "bachat",
                    "పెట్టుబడి", "നിക്ഷേപം", "ಹೂಡಿಕೆ"
                )
            ) -> {
                action = "INVEST_IDLE_SURPLUS"
            }

            containsAny(
                norm,
                listOf(
                    "scan", "scanner", "receive", "camera", "accept money", "collect",
                    "ஸ்கேன்", "வாங்க", "பெறு", "स्कैन", "प्राप्त", "లోడ్", "സ്കാൻ", "ಸ್ಕ್ಯಾನ್"
                )
            ) && !containsAny(norm, listOf("send", "pay", "transfer", "அனுப்பு", "பணம் கொடு", "भेजो")) -> {
                action = "OPEN_RECEIVE_SCANNER"
            }

            containsAny(norm, listOf("ble", "bluetooth", "ப்ளூடூத்", "ब्लूटूथ")) &&
                containsAny(norm, listOf("send", "transfer", "pay", "give", "அனுப்பு", "anuppu", "भेजो", "bhejo", "கொடு")) -> {
                if (extractedAmount == null) {
                    action = "CLARIFY"
                    missingField = "amount_inr"
                } else {
                    action = "BLE_SEND"
                }
            }

            containsAny(
                norm,
                listOf(
                    "mint", "load vault", "add money", "add cash", "pre-mint", "premint", "top up",
                    "வால்ட் சேர்", "பணம் சேர்", "ஏற்று", "சேர்க்க", "मिंट", "पैसे जोड़ो", "लोड"
                )
            ) || (containsAny(norm, listOf("சேர்", "जोड़ो")) && !hasBillNoun) -> {
                if (extractedAmount == null) {
                    action = "CLARIFY"
                    missingField = "amount_inr"
                } else {
                    action = "MINT_VAULT_CASH"
                }
            }

            containsAny(
                norm,
                listOf(
                    "list bill", "due bills", "show bill", "what bill", "pending bill", "upcoming bill",
                    "பில்கள்", "பட்டியல்", "நிலுவை பில்", "என்ன பில்", "enna bill", "बिल दिखाओ", "कौन सा बिल", "pending"
                )
            ) && !containsAny(norm, listOf("pay", "கட்டு", "செலுத்து", "bharo", "चुकता", "create", "add", "podu", "சேர்")) -> {
                action = "LIST_DUE_BILLS"
            }

            (containsAny(
                norm,
                listOf(
                    "create bill", "add bill", "new bill", "remind bill", "bill podu", "podu",
                    "பில் சேர்", "பில் போடு", "புதிய பில்", "बिल जोड़ो", "नया बिल", "बनाओ"
                )
            ) || (hasBillNoun && containsAny(norm, listOf("add", "create", "new", "podu", "சேர்", "போடு", "जोड़ो", "बनाओ")))) -> {
                if (extractedAmount == null) {
                    action = "CLARIFY"
                    missingField = "amount_inr"
                } else {
                    action = "CREATE_BILL"
                }
            }

            (hasBillNoun && containsAny(
                norm,
                listOf(
                    "pay", "settle", "clear", "kattu", "katu", "bharo", "chuka", "celuthu",
                    "கட்டு", "கட்ட", "செலுத்து", "भुगतान", "चुकता", "भरो", "కట్టు", "ചെയ്യുക", "ಪಾವತಿಸಿ"
                )
            )) -> {
                action = "PAY_BILL"
            }

            containsAny(
                norm,
                listOf(
                    "optibeam", "optical", "send", "transfer", "pay", "give",
                    "அனுப்பு", "அனுப்ப", "anuppu", "anupu", "भेजो", "bhejo", "பணம் கொடு", "పంపు", "അയയ്ക്കൂ", "ಕಳುಹಿಸಿ"
                )
            ) -> {
                if (extractedAmount == null) {
                    action = "CLARIFY"
                    missingField = "amount_inr"
                } else {
                    action = "OPTIBEAM_SEND"
                }
            }

            containsAny(
                norm,
                listOf(
                    "balance", "how much", "money left", "leaves", "vault", "account", "evlo", "irukku",
                    "இருப்பு", "எவ்வளவு", "கணக்கு", "பணம்", "बैलेंस", "कितना", "खाता", "पैसा", "kitna",
                    "బ్యాలెన్స్", "എത്ര", "ബാലൻസ്", "ಬ್ಯಾಲೆನ್ಸ್", "ಎಷ್ಟು"
                )
            ) -> {
                action = "CHECK_BALANCE"
            }

            isOpenEndedQuestion || isInquiryQuestion || hasAssetOrReturnTopic -> {
                action = "ANSWER_FINANCIAL_QUESTION"
            }

            else -> {
                action = "CLARIFY"
                missingField = if (extractedAmount == null) "command_or_amount" else "action"
            }
        }

        val transport = if (containsAny(norm, listOf("ble", "bluetooth", "ப்ளூடூத்", "ब्लूटूथ"))) "BLE" else "OPTICAL"
        val channel = if (containsAny(norm, listOf("optibeam", "offline", "ஆஃப்லைன்", "ऑफ़लाइन"))) "OPTIBEAM_OFFLINE" else "WATCH"

        val derivedTag = inferBillerTag(norm)
        val matchedBill = findBestMatchingBill(norm, context.dueBills)
        val derivedTitle = when {
            action == "CREATE_BILL" -> inferBillTitle(text, derivedTag, detectedLang)
            matchedBill != null -> matchedBill.title
            else -> derivedTag.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }

        val reply = when (action) {
            "CLARIFY" -> localizedClarifyQuestion(detectedLang, missingField)
            "OPEN_RECEIVE_SCANNER" -> localizedSimpleActionReply(detectedLang, action, transport)
            else -> ""
        }

        return VoiceNluResult(
            originalTranscript = originalTranscript,
            cleanedTranscript = text,
            englishTranscript = buildOfflineEnglishSummary(action, extractedAmount, derivedTitle, text),
            action = action,
            detectedLanguage = detectedLang,
            amountInr = extractedAmount,
            hopLabel = hopLabel,
            transport = transport,
            channel = channel,
            itemId = matchedBill?.itemId.orEmpty(),
            targetLabel = norm,
            title = derivedTitle,
            billerTag = derivedTag,
            protectedFloorInr = if (action == "SET_PRINCIPAL_FLOOR") extractedAmount else null,
            liquidityPreference = liquidity,
            payoutPreference = payout,
            durationMonths = durationMonths,
            financialGoal = if (action == "INVEST_IDLE_SURPLUS" || action == "ANSWER_FINANCIAL_QUESTION") text else "",
            riskPreference = riskPref,
            missingField = missingField,
            nativeReply = reply,
            usedCloudNlu = false
        )
    }

    /**
     * Guarantee every spoken reply uses exact live Room/server integers & bill details,
     * replacing template placeholders and overriding stale numbers after execution.
     */
    fun reconcileSpokenReply(
        candidateReply: String,
        detectedLanguage: String,
        facts: ExecutionFacts
    ): String {
        val lang = normalizeBcp47(detectedLanguage, "en-IN")
        val resolvedTemplate = candidateReply
            .replace("{balance}", facts.balanceInr.toString())
            .replace("{floor}", facts.floorInr.toString())
            .replace("{surplus}", facts.surplusInr.toString())
            .replace("{amount}", (facts.amountInr ?: 0).toString())
            .replace("{bill_title}", facts.billTitle.ifBlank { "bill" })
            .replace("{count}", facts.dueCount.toString())
            .replace("{due_list}", facts.dueSummaryList)
            .replace("{replays}", facts.blockedReplayCount.toString())
            .replace("{synced}", facts.syncedCount.toString())
            .replace("{pending}", facts.pendingCount.toString())
            .trim()

        val hadPlaceholders = candidateReply.contains("{") && candidateReply.contains("}")
        if (hadPlaceholders && resolvedTemplate.isNotBlank() && !containsForbiddenTerms(resolvedTemplate)) {
            return resolvedTemplate
        }

        if ((facts.action == "CLARIFY" || facts.action == "ANSWER_FINANCIAL_QUESTION") &&
            resolvedTemplate.isNotBlank() &&
            !containsForbiddenTerms(resolvedTemplate)
        ) {
            return resolvedTemplate
        }

        // For numeric/state-changing operations, produce exact verified wording in detected_language
        // so spoken numbers always match Room/AWS execution results identically.
        return buildVerifiedLocalizedReply(lang, facts)
    }

    fun findBestMatchingBill(queryLower: String, bills: List<DueBillSummary>): DueBillSummary? {
        if (bills.isEmpty()) return null
        val expanded = expandCrossScriptBillKeywords(queryLower)
        val tokens = (queryLower.split(Regex("[\\s,.;:!?]+")) + expanded)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.length >= 3 }

        return bills.maxByOrNull { bill ->
            val hay = "${bill.title} ${bill.billerTag} ${bill.itemId}".lowercase(Locale.ROOT)
            var score = 0
            if (queryLower.contains(bill.itemId.lowercase(Locale.ROOT))) score += 20
            tokens.forEach { t ->
                if (hay.contains(t)) score += 3
            }
            score
        }?.takeIf { bill ->
            val hay = "${bill.title} ${bill.billerTag} ${bill.itemId}".lowercase(Locale.ROOT)
            queryLower.contains(bill.itemId.lowercase(Locale.ROOT)) ||
                tokens.any { t -> hay.contains(t) }
        }
    }

    private fun expandCrossScriptBillKeywords(norm: String): List<String> {
        val extra = mutableListOf<String>()
        if (containsAny(norm, listOf("மின்சார", "கரண்ட்", "minsaaram", "minsaram", "current", "बिजली", "bijli", "కరెంట్", "വൈദ്യുതി", "ವಿದ್ಯುತ್"))) {
            extra.add("electricity")
        }
        if (containsAny(norm, listOf("தண்ணீர்", "நீர்", "thanni", "tanni", "पानी", "pani", "నీరు", "വെള്ളം", "ನೀರು"))) {
            extra.add("water")
        }
        if (containsAny(norm, listOf("மொபைல்", "ரீசார்ஜ்", "போன்", "phone", "रिचार्ज", "मोबाइल"))) {
            extra.add("mobile")
            extra.add("recharge")
        }
        if (containsAny(norm, listOf("இன்டர்நெட்", "வைஃபை", "wifi", "broadband", "इंटरनेट", "नेट"))) {
            extra.add("internet")
        }
        if (containsAny(norm, listOf("கடன்", "லோன்", "emi", "कर्ज", "लोन"))) {
            extra.add("loan")
        }
        return extra
    }

    private fun inferBillerTag(norm: String): String = when {
        containsAny(norm, listOf("electric", "current", "minsaaram", "minsaram", "மின்சார", "கரண்ட்", "बिजली", "bijli", "కరెంట్", "വൈദ്യുതി", "ವಿದ್ಯುತ್")) -> "Electricity"
        containsAny(norm, listOf("water", "thanni", "தண்ணீர்", "पानी", "pani", "నీరు", "വെള്ളം", "ನೀರು")) -> "Water"
        containsAny(norm, listOf("mobile", "recharge", "மொபைல்", "ரீசார்ஜ்", "रिचार्ज", "मोबाइल")) -> "Mobile"
        containsAny(norm, listOf("internet", "wifi", "broadband", "இன்டர்நெட்", "इंटरनेट")) -> "Internet"
        containsAny(norm, listOf("loan", "emi", "கடன்", "லோன்", "कर्ज")) -> "Loan"
        else -> "Other"
    }

    private fun inferBillTitle(rawText: String, billerTag: String, lang: String): String {
        val trimmed = rawText
            .replace(Regex("(?:add|create|new|bill|podu|₹|\\d+)", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (trimmed.length >= 3 && billerTag == "Other") {
            return trimmed.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        if (billerTag != "Other") return "$billerTag bill"
        return when (lang) {
            "ta-IN" -> "பயன்பாட்டு பில்"
            "hi-IN" -> "उपयोगिता बिल"
            else -> "Utility bill"
        }
    }

    fun detectLanguageBcp47(text: String, fallbackBcp47: String = "en-IN"): String {
        for (ch in text) {
            val code = ch.code
            when {
                code in 0x0B80..0x0BFF -> return "ta-IN"
                code in 0x0900..0x097F -> return "hi-IN"
                code in 0x0C00..0x0C7F -> return "te-IN"
                code in 0x0D00..0x0D7F -> return "ml-IN"
                code in 0x0C80..0x0CFF -> return "kn-IN"
            }
        }
        val lower = text.lowercase(Locale.ROOT)
        if (containsAny(
                lower,
                listOf(
                    "evlo", "evalo", "irukku", "kaasu", "panam", "kattu", "anuppu", "anupu",
                    "podu", "pannu", "pannuna", "pannina", "kedaikum", "kidaikum", "paaru",
                    "minsaaram", "minsaram", "thanni", "venum", "kudu", "enna", "ennoda",
                    "enaku", "enakku", "edhula", "aachu", "panniru", "sollu", "kaattu",
                    "kodu", "thangam", "udane"
                )
            )
        ) {
            return "ta-IN"
        }
        if (containsAny(
                lower,
                listOf(
                    "kitna", "kitne", "bhejo", "bharo", "dikhao", "paisa", "paise",
                    "khata", "bijli", "pani", "karo", "nivesh", "rakho", "bachao", "kya", "hai"
                )
            )
        ) {
            return "hi-IN"
        }
        // Pure English command words should reply in English even if previous chat turn was regional.
        if (containsAny(
                lower,
                listOf(
                    "show", "check", "balance", "due", "bills", "send", "pay", "create",
                    "invest", "surplus", "floor", "sync", "replay", "guard", "scan", "open",
                    "proceed", "confirm", "cancel", "capital", "return", "low risk", "yes"
                )
            )
        ) {
            return "en-IN"
        }
        return normalizeBcp47(fallbackBcp47, "en-IN")
    }

    private fun extractDurationMonths(normLower: String): Int? {
        val yrMatch = Regex("\\b(\\d{1,2})\\s*(?:year|years|yr|yrs|வருடம்|साल)\\b").find(normLower)
        if (yrMatch != null) {
            val yrs = yrMatch.groupValues[1].toIntOrNull()
            if (yrs != null && yrs in 1..5) return yrs * 12
        }
        val moMatch = Regex("\\b(\\d{1,2})\\s*(?:month|months|mo|மாதம்|மாத|महीने|महीना)\\b").find(normLower)
        if (moMatch != null) {
            val mos = moMatch.groupValues[1].toIntOrNull()
            if (mos != null && mos in 3..60) return mos
        }
        return null
    }

    private fun stripDurationPhrases(normLower: String): String =
        normLower.replace(
            Regex("\\b\\d{1,2}\\s*(?:year|years|yr|yrs|month|months|mo|வருடம்|மாதம்|மாத|साल|महीने|महीना)\\b"),
            " "
        )

    private fun extractRupeeAmount(normLower: String): Int? {
        val direct = Regex("(?:₹|rs\\.?|inr)?\\s*([0-9][0-9,]{0,6})").find(normLower)
        if (direct != null) {
            val parsed = direct.groupValues[1].replace(",", "").toIntOrNull()
            if (parsed != null && parsed >= 0) return parsed
        }
        val words = mapOf(
            "five hundred" to 500, "thousand" to 1000, "hundred" to 100, "fifty" to 50,
            "nooru" to 100, "ayiram" to 1000, "aayiram" to 1000, "ainooru" to 500,
            "நூறு" to 100, "ஆயிரம்" to 1000, "ஐநூறு" to 500,
            "सौ" to 100, "हज़ार" to 1000, "हजार" to 1000, "sau" to 100, "hazar" to 1000
        )
        words.forEach { (w, value) ->
            if (normLower.contains(w)) return value
        }
        return null
    }

    private fun normalizeUnicodeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val c = ch.code
            val mapped = when {
                c in 0x0966..0x096F -> ('0'.code + (c - 0x0966)).toChar() // Devanagari
                c in 0x0BE6..0x0BEF -> ('0'.code + (c - 0x0BE6)).toChar() // Tamil
                c in 0x0C66..0x0C6F -> ('0'.code + (c - 0x0C66)).toChar() // Telugu
                c in 0x0CE6..0x0CEF -> ('0'.code + (c - 0x0CE6)).toChar() // Kannada
                c in 0x0D66..0x0D6F -> ('0'.code + (c - 0x0D66)).toChar() // Malayalam
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun buildOfflineEnglishSummary(action: String, amount: Int?, title: String, raw: String): String =
        when (action) {
            "CHECK_BALANCE" -> "Check balance and principal protection status"
            "MINT_VAULT_CASH" -> "Load ₹${amount ?: 0} into vault"
            "OPTIBEAM_SEND" -> "Send ₹${amount ?: 0} via optical code"
            "BLE_SEND" -> "Send ₹${amount ?: 0} via Bluetooth"
            "OPEN_RECEIVE_SCANNER" -> "Open payment receive scanner"
            "CREATE_BILL" -> "Create due bill $title for ₹${amount ?: 0}"
            "LIST_DUE_BILLS" -> "List unpaid due bills"
            "PAY_BILL" -> "Pay due bill $title"
            "SET_PRINCIPAL_FLOOR" -> "Set protected principal floor to ₹${amount ?: 0}"
            "INVEST_IDLE_SURPLUS" -> "Prepare idle surplus investment consent"
            "SYNC_NOW" -> "Sync offline queue with server"
            "TEST_REPLAY_GUARD" -> "Verify anti-replay protection"
            else -> raw
        }

    private fun localizedClarifyQuestion(lang: String, missingField: String): String = when (lang) {
        "ta-IN" -> if (missingField == "protected_floor_inr") {
            "பாதுகாக்க வேண்டிய அசல் தொகை எவ்வளவு ரூபாய் என்பதைக் கூறுங்கள்?"
        } else {
            "எவ்வளவு ரூபாய் என்பதைக் கூறுங்கள்?"
        }
        "hi-IN" -> if (missingField == "protected_floor_inr") {
            "कृपया बताएं कि कितनी मूल राशि सुरक्षित रखनी है?"
        } else {
            "कृपया बताएं कि कितने रुपये के लिए यह काम करना है?"
        }
        "te-IN" -> "దయచేసి ఎంత రూపాయలో చెప్పగలరా?"
        "ml-IN" -> "ദയവായി എത്ര രൂപയാണെന്ന് പറയാമോ?"
        "kn-IN" -> "ದಯವಿಟ್ಟು ಎಷ್ಟು ರೂಪಾಯಿ ಎಂದು ಹೇಳುವಿರಾ?"
        else -> if (missingField == "protected_floor_inr") {
            "What protected principal floor amount in rupees would you like to set?"
        } else {
            "Could you tell me the exact rupee amount?"
        }
    }

    private fun localizedSimpleActionReply(lang: String, action: String, transport: String): String = when (lang) {
        "ta-IN" -> if (transport == "BLE") "புளூடூத் பெறுதல் ஸ்கேன் திறக்கப்பட்டது." else "பணம் பெற கேமரா ஸ்கேனர் திறக்கப்பட்டது."
        "hi-IN" -> if (transport == "BLE") "ब्लूटूथ रिसीव स्कैन शुरू हो गया है।" else "पैसे प्राप्त करने के लिए कैमरा स्कैनर खुल गया है।"
        "te-IN" -> if (transport == "BLE") "బ్లూటూత్ రిసీవ్ స్కాన్ ప్రారంభమైంది." else "చెల్లింపు స్వీకరణ స్కానర్ తెరవబడింది."
        "ml-IN" -> if (transport == "BLE") "ബ്ലൂടൂത്ത് സ്വീകരണ സ്കാൻ തുറന്നു." else "പണം സ്വീകരിക്കാനുള്ള സ്കാനർ തുറന്നു."
        "kn-IN" -> if (transport == "BLE") "ಬ್ಲೂಟೂತ್ ಸ್ವೀಕಾರ ಸ್ಕ್ಯಾನ್ ತೆರೆಯಲಾಗಿದೆ." else "ಪಾವತಿ ಸ್ವೀಕರಿಸುವ ಸ್ಕ್ಯಾನರ್ ತೆರೆಯಲಾಗಿದೆ."
        else -> if (transport == "BLE") "Opened Bluetooth receive scanner." else "Opened camera receive scanner."
    }

    fun localizedErrorReply(lang: String, errorCode: String, balanceInr: Int = 0, neededInr: Int = 0): String =
        when (errorCode) {
            "INSUFFICIENT_BALANCE" -> when (lang) {
                "ta-IN" -> "பணம் போதுமானதாக இல்லை. உங்கள் இருப்பு ₹$balanceInr, தேவை ₹$neededInr."
                "hi-IN" -> "पर्याप्त शेष राशि नहीं है। आपका बैलेंस ₹$balanceInr है और आवश्यकता ₹$neededInr है।"
                "te-IN" -> "సరిపడా బ్యాలెన్స్ లేదు. మీ బ్యాలెన్స్ ₹$balanceInr, అవసరం ₹$neededInr."
                "ml-IN" -> "മതിയായ ബാലൻസ് ഇല്ല. നിങ്ങളുടെ ബാലൻസ് ₹$balanceInr ആണ്, ആവശ്യമുള്ളത് ₹$neededInr."
                "kn-IN" -> "ಸಾಕಷ್ಟು ಬ್ಯಾಲೆನ್ಸ್ ಇಲ್ಲ. ನಿಮ್ಮ ಬ್ಯಾಲೆನ್ಸ್ ₹$balanceInr, ಅಗತ್ಯ ₹$neededInr."
                else -> "Insufficient balance. Available balance is ₹$balanceInr and ₹$neededInr is needed."
            }
            "INVALID_MINT_AMOUNT" -> when (lang) {
                "ta-IN" -> "₹1 முதல் ₹50,000 வரையிலான தொகையைக் கூறவும்."
                "hi-IN" -> "कृपया ₹1 से ₹50,000 के बीच की सही राशि बोलें।"
                "te-IN" -> "దయచేసి ₹1 నుండి ₹50,000 మధ్య మొత్తాన్ని చెప్పండి."
                "ml-IN" -> "ദയവായി ₹1 മുതൽ ₹50,000 വരെയുള്ള തുക പറയുക."
                "kn-IN" -> "ದಯವಿಟ್ಟು ₹1 ರಿಂದ ₹50,000 ಒಳಗಿನ ಮೊತ್ತವನ್ನು ಹೇಳಿ."
                else -> "Enter a valid amount between ₹1 and ₹50,000."
            }
            "HOP_LIMIT_EXCEEDED" -> when (lang) {
                "ta-IN" -> "அதிகபட்சம் 5 பரிமாற்ற படிகள் மட்டுமே அனுமதிக்கப்படும்."
                "hi-IN" -> "अधिकतम 5 ऑफ़लाइन चरणों की सीमा पार हो गई है।"
                "te-IN" -> "గరిష్టంగా 5 ఆఫ్‌లైన్ దశలు మాత్రమే అనుమతించబడతాయి."
                "ml-IN" -> "പരമാവധി 5 ഓഫ്‌ലൈൻ ഘട്ടങ്ങൾ മാത്രമേ അനുവദിക്കൂ."
                "kn-IN" -> "ಗರಿಷ್ಠ 5 ಆಫ್‌ಲೈನ್ ಹಂತಗಳು ಮಾತ್ರ ಅನುಮತಿಸಲಾಗಿದೆ."
                else -> "Hop limit exceeded: maximum 5 offline hops allowed."
            }
            "REPLAY_DUPLICATE" -> when (lang) {
                "ta-IN" -> "நகல் பரிமாற்றம் பாதுகாப்பு மூலம் தடுக்கப்பட்டது."
                "hi-IN" -> "दोबारा उपयोग का प्रयास सुरक्षा द्वारा रोका गया।"
                "te-IN" -> "నకిలీ పునరావృత బదిలీ నిరోధించబడింది."
                "ml-IN" -> "ഇരട്ടിപ്പ് കൈമാറ്റം സുരക്ഷാ സംവിധാനം തടഞ്ഞു."
                "kn-IN" -> "ನಕಲಿ ಮರುಬಳಕೆ ಪ್ರಯತ್ನವನ್ನು ತಡೆಯಲಾಗಿದೆ."
                else -> "Duplicate transfer blocked by replay guard."
            }
            else -> localizedClarifyQuestion(lang, "")
        }

    fun localizedInvestmentProposalReply(
        lang: String,
        planTitle: String,
        riskTier: String,
        annualRatePct: Float,
        amountInr: Int,
        durationMonths: Int,
        projectedReturnInr: Int,
        floorInr: Int
    ): String {
        val rate = "%.1f".format(annualRatePct)
        return when (lang) {
            "ta-IN" -> "உங்களுக்காக $planTitle ($riskTier, ஆண்டுக்கு $rate%) திட்டம் ₹$amountInr தொகைக்கு $durationMonths மாதங்களுக்கு அமைக்கப்பட்டுள்ளது (எதிர்பார்க்கப்படும் வருமானம் +₹$projectedReturnInr, பாதுகாக்கப்பட்ட அசல் ₹$floorInr தொடப்படாது). முதலீடு செய்ய 'தொடரவும்' என கூறவும் அல்லது உறுதிப்படுத்தவும்."
            "hi-IN" -> "आपके लिए $planTitle ($riskTier, $rate% वार्षिक) योजना ₹$amountInr के लिए $durationMonths महीने हेतु तैयार की गई है (अनुमानित लाभ +₹$projectedReturnInr, सुरक्षित मूलधन ₹$floorInr अछूता रहेगा)। निवेश करने के लिए 'आगे बढ़ो' बोलें या पुष्टि करें।"
            "te-IN" -> "మీ కోసం $planTitle ($riskTier, సంవత్సరానికి $rate%) ప్రణాళిక ₹$amountInr మొత్తానికి $durationMonths నెలలకు సిద్ధం చేయబడింది (అంచనా రాబడి +₹$projectedReturnInr, రక్షిత మూలధనం ₹$floorInr తాకబడదు). పెట్టుబడి పెట్టడానికి 'అవును' అని చెప్పండి లేదా నిర్ధారించండి."
            "ml-IN" -> "നിങ്ങൾക്കായി $planTitle ($riskTier, വാർഷികം $rate%) പദ്ധതി ₹$amountInr തുകയ്ക്ക് $durationMonths മാസത്തേക്ക് ക്രമീകരിച്ചിരിക്കുന്നു (പ്രതീക്ഷിത ലാഭം +₹$projectedReturnInr, സംരക്ഷിത തുക ₹$floorInr സുരക്ഷിതം). നിക്ഷേപിക്കാൻ 'ശരി' എന്ന് പറയുക അല്ലെങ്കിൽ സ്ഥിരീകരിക്കുക."
            "kn-IN" -> "ನಿಮಗಾಗಿ $planTitle ($riskTier, ವಾರ್ಷಿಕ $rate%) ಯೋಜನೆಯನ್ನು ₹$amountInr ಮೊತ್ತಕ್ಕೆ $durationMonths ತಿಂಗಳಿಗೆ ಸಿದ್ಧಪಡಿಸಲಾಗಿದೆ (ನಿರೀಕ್ಷಿತ ಆದಾಯ +₹$projectedReturnInr, ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹$floorInr ಮುಟ್ಟಲಾಗುವುದಿಲ್ಲ). ಹೂಡಿಕೆ ಮಾಡಲು 'ಮುಂದುವರಿಸಿ' ಎಂದು ಹೇಳಿ ಅಥವಾ ದೃಢೀಕರಿಸಿ."
            else -> "Configured $planTitle ($riskTier, $rate% p.a.) for ₹$amountInr over $durationMonths months (projected return +₹$projectedReturnInr; protected floor ₹$floorInr stays untouched). Say 'proceed' or tap Proceed to invest."
        }
    }

    fun localizedInvestmentConfirmedReply(
        lang: String,
        planTitle: String,
        amountInr: Int,
        floorInr: Int
    ): String = when (lang) {
        "ta-IN" -> "$planTitle திட்டத்தில் ₹$amountInr முதலீடு உறுதி செய்யப்பட்டது. பாதுகாக்கப்பட்ட அசல் ₹$floorInr பாதுகாப்பாக உள்ளது."
        "hi-IN" -> "$planTitle में ₹$amountInr का निवेश सफलतापूर्वक पूरा हो गया है। आपका सुरक्षित मूलधन ₹$floorInr सुरक्षित है।"
        "te-IN" -> "$planTitle లో ₹$amountInr పెట్టుబడి నిర్ధారించబడింది. మీ రక్షిత మూలధనం ₹$floorInr సురక్షితంగా ఉంది."
        "ml-IN" -> "$planTitle പദ്ധതിയിൽ ₹$amountInr നിക്ഷേപം പൂർത്തിയായി. നിങ്ങളുടെ സംരക്ഷിത തുക ₹$floorInr സുരക്ഷിതമാണ്."
        "kn-IN" -> "$planTitle ನಲ್ಲಿ ₹$amountInr ಹೂಡಿಕೆ ಪೂರ್ಣಗೊಂಡಿದೆ. ನಿಮ್ಮ ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹$floorInr ಸುರಕ್ಷಿತವಾಗಿದೆ."
        else -> "Invested ₹$amountInr in $planTitle. Your protected principal floor ₹$floorInr remains untouched."
    }

    fun localizedOperationProposalReply(lang: String, summary: String): String = when (lang) {
        "ta-IN" -> "அமைக்கப்பட்டது: $summary. செயல்படுத்த 'தொடரவும்' என கூறவும் அல்லது உறுதிப்படுத்தவும்."
        "hi-IN" -> "तैयार किया गया: $summary। पूरा करने के लिए 'आगे बढ़ो' बोलें या पुष्टि करें।"
        "te-IN" -> "సిద్ధం చేయబడింది: $summary. పూర్తి చేయడానికి 'అవును' అని చెప్పండి లేదా నిర్ధారించండి."
        "ml-IN" -> "ക്രമീകരിച്ചത്: $summary. പൂർത്തിയാക്കാൻ 'ശരി' എന്ന് പറയുക അല്ലെങ്കിൽ സ്ഥിരീകരിക്കുക."
        "kn-IN" -> "ಸಿದ್ಧಪಡಿಸಲಾಗಿದೆ: $summary. ಪೂರ್ಣಗೊಳಿಸಲು 'ಸರಿ' ಎಂದು ಹೇಳಿ ಅಥವಾ ದೃಢೀಕರಿಸಿ."
        else -> "Configured: $summary. Say 'proceed' or tap Proceed to confirm."
    }

    fun localizedCancelledReply(lang: String): String = when (lang) {
        "ta-IN" -> "ரத்து செய்யப்பட்டது. எந்தத் தொகையும் மாற்றப்படவில்லை."
        "hi-IN" -> "रद्द कर दिया गया। कोई राशि नहीं काटी गई है।"
        "te-IN" -> "రద్దు చేయబడింది. ఏ మొత్తమూ మార్చబడలేదు."
        "ml-IN" -> "റദ്ദാക്കി. ഒരു തുകയും മാറ്റിയിട്ടില്ല."
        "kn-IN" -> "ರದ್ದುಗೊಳಿಸಲಾಗಿದೆ. ಯಾವುದೇ ಮೊತ್ತವನ್ನು ವರ್ಗಾಯಿಸಲಾಗಿಲ್ಲ."
        else -> "Cancelled. No funds were moved."
    }

    fun localizedNothingPendingReply(lang: String): String = when (lang) {
        "ta-IN" -> "தற்போது உறுதிப்படுத்த வேண்டிய செயல் எதுவும் இல்லை. புதிய கட்டளையைக் கூறவும்."
        "hi-IN" -> "अभी पुष्टि के लिए कोई लंबित कार्य नहीं है। कृपया नया निर्देश बोलें।"
        "te-IN" -> "ప్రస్తుతం నిర్ధారించాల్సిన చర్య ఏదీ లేదు. కొత్త ఆదేశాన్ని చెప్పండి."
        "ml-IN" -> "നിലവിൽ സ്ഥിരീകരിക്കേണ്ട പ്രവർത്തനങ്ങൾ ഒന്നുമില്ല. പുതിയ നിർദ്ദേശം പറയുക."
        "kn-IN" -> "ಪ್ರಸ್ತುತ ದೃಢೀಕರಿಸಲು ಯಾವುದೇ ಕಾರ್ಯವಿಲ್ಲ. ಹೊಸ ಆದೇಶವನ್ನು ಹೇಳಿ."
        else -> "There is no pending operation to confirm right now. Speak a new command."
    }

    private fun buildVerifiedLocalizedReply(lang: String, facts: ExecutionFacts): String {
        if (facts.errorDetail.isNotBlank()) {
            return facts.errorDetail
        }
        return when (facts.action) {
            "CHECK_BALANCE" -> when (lang) {
                "ta-IN" -> "உங்கள் வால்ட் இருப்பு ₹${facts.balanceInr}. பாதுகாக்கப்பட்ட அசல் ₹${facts.floorInr}, முதலீடு செய்யக்கூடிய உபரி ₹${facts.surplusInr}."
                "hi-IN" -> "आपका खाता शेष ₹${facts.balanceInr} है। सुरक्षित मूलधन ₹${facts.floorInr} और निवेश योग्य अधिशेष ₹${facts.surplusInr} है।"
                "te-IN" -> "మీ బ్యాలెన్స్ ₹${facts.balanceInr}. రక్షిత మూలధనం ₹${facts.floorInr}, అదనపు నిల్వ ₹${facts.surplusInr}."
                "ml-IN" -> "നിങ്ങളുടെ ബാലൻസ് ₹${facts.balanceInr} ആണ്. സംരക്ഷിത തുക ₹${facts.floorInr}, അധിക തുക ₹${facts.surplusInr}."
                "kn-IN" -> "ನಿಮ್ಮ ಬ್ಯಾಲెನ್ಸ್ ₹${facts.balanceInr}. ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹${facts.floorInr}, ಹೆಚ್ಚುವರಿ ₹${facts.surplusInr}."
                else -> "Your vault balance is ₹${facts.balanceInr}. Protected principal floor is ₹${facts.floorInr} and investable surplus is ₹${facts.surplusInr}."
            }

            "MINT_VAULT_CASH" -> when (lang) {
                "ta-IN" -> "உங்கள் வால்ட்டில் ₹${facts.amountInr ?: 0} சேர்க்கப்பட்டது. புதிய இருப்பு ₹${facts.balanceInr}."
                "hi-IN" -> "आपके वॉल्ट में ₹${facts.amountInr ?: 0} जोड़े गए। नया शेष ₹${facts.balanceInr} है।"
                "te-IN" -> "మీ వాలెట్‌లో ₹${facts.amountInr ?: 0} జతచేయబడ్డాయి. కొత్త బ్యాలెన్స్ ₹${facts.balanceInr}."
                "ml-IN" -> "നിങ്ങളുടെ വോൾട്ടിൽ ₹${facts.amountInr ?: 0} ചേർത്തു. പുതിയ ബാലൻസ് ₹${facts.balanceInr}."
                "kn-IN" -> "ನಿಮ್ಮ ವಾಲ್ಟ್‌ಗೆ ₹${facts.amountInr ?: 0} ಸೇರಿಸಲಾಗಿದೆ. ಹೊಸ ಬ್ಯಾಲೆನ್ಸ್ ₹${facts.balanceInr}."
                else -> "Added ₹${facts.amountInr ?: 0} to your vault. Updated balance is ₹${facts.balanceInr}."
            }

            "OPTIBEAM_SEND" -> when (lang) {
                "ta-IN" -> "₹${facts.amountInr ?: 0} அனுப்ப ஆப்டிகல் குறியீடு தயார். மீதி இருப்பு ₹${facts.balanceInr}."
                "hi-IN" -> "₹${facts.amountInr ?: 0} भेजने के लिए ऑप्टिकल कोड तैयार है। शेष राशि ₹${facts.balanceInr} है।"
                "te-IN" -> "₹${facts.amountInr ?: 0} పంపడానికి ఆప్టికల్ కోడ్ సిద్ధంగా ఉంది. మిగిలిన బ్యాలెన్స్ ₹${facts.balanceInr}."
                "ml-IN" -> "₹${facts.amountInr ?: 0} അയയ്ക്കാൻ ഒപ്റ്റിക്കൽ കോഡ് തയ്യാർ. ബാക്കി ബാലൻസ് ₹${facts.balanceInr}."
                "kn-IN" -> "₹${facts.amountInr ?: 0} ಕಳುಹಿಸಲು ಆಪ್ಟಿಕಲ್ ಕೋಡ್ ಸಿದ್ಧವಾಗಿದೆ. ಉಳಿದ ಬ್ಯಾಲెన్స్ ₹${facts.balanceInr}."
                else -> "Optical transfer ready for ₹${facts.amountInr ?: 0}. Remaining balance is ₹${facts.balanceInr}."
            }

            "BLE_SEND" -> when (lang) {
                "ta-IN" -> "புளூடூத் மூலம் ₹${facts.amountInr ?: 0} அனுப்ப தயாராக உள்ளது. மீதி இருப்பு ₹${facts.balanceInr}."
                "hi-IN" -> "ब्लूटूथ से ₹${facts.amountInr ?: 0} भेजने के लिए तैयार है। शेष राशि ₹${facts.balanceInr} है।"
                "te-IN" -> "బ్లూటూత్ ద్వారా ₹${facts.amountInr ?: 0} పంపడానికి సిద్ధంగా ఉంది. మిగిలిన బ్యాలెన్స్ ₹${facts.balanceInr}."
                "ml-IN" -> "ബ്ലൂടൂത്ത് വഴി ₹${facts.amountInr ?: 0} അയയ്ക്കാൻ തയ്യാർ. ബാക്കി ബാലൻസ് ₹${facts.balanceInr}."
                "kn-IN" -> "ಬ್ಲೂಟೂತ್ ಮೂಲಕ ₹${facts.amountInr ?: 0} ಕಳುಹಿಸಲು ಸಿದ್ಧವಾಗಿದೆ. ಉಳಿದ ಬ್ಯಾಲೆನ್ಸ್ ₹${facts.balanceInr}."
                else -> "Bluetooth transfer broadcasting for ₹${facts.amountInr ?: 0}. Remaining balance is ₹${facts.balanceInr}."
            }

            "OPEN_RECEIVE_SCANNER" -> localizedSimpleActionReply(lang, facts.action, if (facts.dueSummaryList == "BLE") "BLE" else "OPTICAL")

            "CREATE_BILL" -> when (lang) {
                "ta-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) பில் சேர்க்கப்பட்டது."
                "hi-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) का बिल जोड़ दिया गया है।"
                "te-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) బిల్లు జోడించబడింది."
                "ml-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) ബിൽ ചേർത്തു."
                "kn-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) ಬಿಲ್ ಸೇರಿಸಲಾಗಿದೆ."
                else -> "Added ${facts.billTitle} for ₹${facts.amountInr ?: 0}."
            }

            "LIST_DUE_BILLS" -> when {
                facts.dueCount == 0 -> when (lang) {
                    "ta-IN" -> "நிலுவையில் உள்ள பில்கள் எதுவும் இல்லை."
                    "hi-IN" -> "कोई बकाया बिल नहीं है।"
                    "te-IN" -> "బాకీ ఉన్న బిల్లులు ఏవీ లేవు."
                    "ml-IN" -> "അടയ്ക്കാനുള്ള ബില്ലുകൾ ഒന്നുമില്ല."
                    "kn-IN" -> "ಬಾಕಿ ಇರುವ ಯಾವುದೇ ಬಿಲ್‌ಗಳಿಲ್ಲ."
                    else -> "You have no unpaid due bills."
                }
                else -> when (lang) {
                    "ta-IN" -> "உங்களிடம் ${facts.dueCount} நிலுவை பில்கள் உள்ளன: ${facts.dueSummaryList}."
                    "hi-IN" -> "आपके पास ${facts.dueCount} बकाया बिल हैं: ${facts.dueSummaryList}।"
                    "te-IN" -> "మీ వద్ద ${facts.dueCount} బాకీ బిల్లులు ఉన్నాయి: ${facts.dueSummaryList}."
                    "ml-IN" -> "നിങ്ങൾക്ക് ${facts.dueCount} ബില്ലുകൾ അടയ്ക്കാനുണ്ട്: ${facts.dueSummaryList}."
                    "kn-IN" -> "ನಿಮ್ಮ ಬಳಿ ${facts.dueCount} ಬಾಕಿ ಬಿಲ್‌ಗಳಿವೆ: ${facts.dueSummaryList}."
                    else -> "You have ${facts.dueCount} unpaid bills: ${facts.dueSummaryList}."
                }
            }

            "PAY_BILL" -> when (lang) {
                "ta-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) கட்டணம் செயலாக்கப்பட்டது. இருப்பு ₹${facts.balanceInr}."
                "hi-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) का भुगतान शुरू हो गया है। शेष ₹${facts.balanceInr} है।"
                "te-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) చెల్లింపు ప్రారంభమైంది. మిగిలిన బ్యాలెన్స్ ₹${facts.balanceInr}."
                "ml-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) ബിൽ പേയ്മെന്റ് ആരംഭിച്ചു. ബാക്കി ₹${facts.balanceInr}."
                "kn-IN" -> "${facts.billTitle} (₹${facts.amountInr ?: 0}) ಪಾವತಿ ಪ್ರಾರಂಭವಾಗಿದೆ. ಉಳಿದ ಬ್ಯಾಲెన్స్ ₹${facts.balanceInr}."
                else -> "Processed payment of ₹${facts.amountInr ?: 0} for ${facts.billTitle}. Remaining balance is ₹${facts.balanceInr}."
            }

            "SET_PRINCIPAL_FLOOR" -> when (lang) {
                "ta-IN" -> "பாதுகாக்கப்பட்ட அசல் ₹${facts.floorInr} ஆக அமைக்கப்பட்டது. முதலீடு செய்யக்கூடிய உபரி ₹${facts.surplusInr}."
                "hi-IN" -> "सुरक्षित मूलधन ₹${facts.floorInr} तय किया गया। निवेश योग्य अधिशेष ₹${facts.surplusInr} है।"
                "te-IN" -> "రక్షిత మూలధనం ₹${facts.floorInr} కు సెట్ చేయబడింది. పెట్టుబడికి అదనపు మొత్తం ₹${facts.surplusInr}."
                "ml-IN" -> "സംരക്ഷിത മൂലധനം ₹${facts.floorInr} ആയി നിശ്ചയിച്ചു. നിക്ഷേപിക്കാവുന്ന അധിക തുക ₹${facts.surplusInr}."
                "kn-IN" -> "ಸುರಕ್ಷಿತ ಮೂಲಧನವನ್ನು ₹${facts.floorInr} ಕ್ಕೆ ನಿಗದಿಪಡಿಸಲಾಗಿದೆ. ಹೂಡಿಕೆಗೆ ಹೆಚ್ಚುವರಿ ₹${facts.surplusInr}."
                else -> "Protected principal floor updated to ₹${facts.floorInr}. Investable surplus is ₹${facts.surplusInr}."
            }

            "INVEST_IDLE_SURPLUS" -> if (facts.surplusInr <= 0) {
                when (lang) {
                    "ta-IN" -> "உங்கள் இருப்பு ₹${facts.balanceInr}, பாதுகாக்கப்பட்ட அசல் ₹${facts.floorInr} விட அதிக உபரி இல்லை. அசல் தொகை தொடப்படாது."
                    "hi-IN" -> "आपका शेष ₹${facts.balanceInr} सुरक्षित मूलधन ₹${facts.floorInr} से अधिक नहीं है। मूलधन को छुआ नहीं जाएगा।"
                    "te-IN" -> "మీ బ్యాలెన్స్ ₹${facts.balanceInr} రక్షిత మూలధనం ₹${facts.floorInr} కంటే ఎక్కువ లేదు. అసలు మొత్తం తాకబడదు."
                    "ml-IN" -> "നിങ്ങളുടെ ബാലൻസ് ₹${facts.balanceInr} സംരക്ഷിത തുക ₹${facts.floorInr} നേക്കാൾ കൂടുതലല്ല. മൂലധനം തൊടില്ല."
                    "kn-IN" -> "ನಿಮ್ಮ ಬ್ಯಾಲೆನ್ಸ್ ₹${facts.balanceInr} ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹${facts.floorInr} ಗಿಂತ ಹೆಚ್ಚಿಲ್ಲ. ಮೂಲಧನವನ್ನು ಮುಟ್ಟಲಾಗುವುದಿಲ್ಲ."
                    else -> "No idle surplus above your protected principal floor of ₹${facts.floorInr}. Current balance is ₹${facts.balanceInr} and your principal remains untouched."
                }
            } else {
                when (lang) {
                    "ta-IN" -> "₹${facts.surplusInr} உபரி முதலீட்டிற்கு தயாராக உள்ளது. பாதுகாக்கப்பட்ட அசல் ₹${facts.floorInr} பாதுகாப்பாக இருக்கும். பயோமெட்ரிக் அனுமதி அளிக்கவும்."
                    "hi-IN" -> "₹${facts.surplusInr} अधिशेष निवेश के लिए तैयार है। सुरक्षित मूलधन ₹${facts.floorInr} सुरक्षित रहेगा। कृपया बायोमेट्रिक अनुमति दें।"
                    "te-IN" -> "₹${facts.surplusInr} అదనపు మొత్తం పెట్టుబడికి సిద్ధంగా ఉంది. రక్షిత మూలధనం ₹${facts.floorInr} సురಕ್ಷితంగా ఉంటుంది. బయోమెట్రిక్ అనుమతి ఇవ్వండి."
                    "ml-IN" -> "₹${facts.surplusInr} അധിക തുക നിക്ഷേപത്തിന് തയ്യാർ. സംരക്ഷിത തുക ₹${facts.floorInr} സുരക്ഷിതമായിരിക്കും. ബയോമെട്രിക് അനുമതി നൽകുക."
                    "kn-IN" -> "₹${facts.surplusInr} ಹೆಚ್ಚುವರಿ ಮೊತ್ತ ಹೂಡಿಕೆಗೆ ಸಿದ್ಧವಾಗಿದೆ. ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹${facts.floorInr} ಸುರಕ್ಷಿತವಾಗಿರುತ್ತದೆ. ಬಯೋಮೆಟ್ರಿಕ್ ಅನುಮತಿ ನೀಡಿ."
                    else -> "Prepared ₹${facts.surplusInr} investable surplus while keeping ₹${facts.floorInr} principal untouched. Confirm with biometric consent."
                }
            }

            "SYNC_NOW" -> when (lang) {
                "ta-IN" -> "ஒத்திசைவு தொடங்கப்பட்டது. வரிசையில் ${facts.pendingCount} பரிவர்த்தனைகள் உள்ளன."
                "hi-IN" -> "सिंक शुरू हो गया है। कतार में ${facts.pendingCount} लंबित कार्य हैं।"
                "te-IN" -> "సింక్ ప్రారంభమైంది. క్యూలో ${facts.pendingCount} పెండింగ్ అంశాలు ఉన్నాయి."
                "ml-IN" -> "സിങ്ക് ആരംഭിച്ചു. ക്യൂവിൽ ${facts.pendingCount} ഇനങ്ങൾ ബാക്കിയുണ്ട്."
                "kn-IN" -> "ಸಿಂಕ್ ಪ್ರಾರಂಭವಾಗಿದೆ. ಸಾಲಿನಲ್ಲಿ ${facts.pendingCount} ಬಾಕಿ ಇವೆ."
                else -> "Sync triggered. ${facts.pendingCount} pending item(s) remaining in queue."
            }

            "TEST_REPLAY_GUARD" -> when (lang) {
                "ta-IN" -> "நகல் பயன்பாடு தடுக்கப்பட்டது. மொத்த தடுக்கப்பட்டவை ${facts.blockedReplayCount}."
                "hi-IN" -> "दोहराव रोक जांच सफल। कुल अवरुद्ध संख्या ${facts.blockedReplayCount} है।"
                "te-IN" -> "నకిలీ పునరావృత నిరోధక తనిఖీ పూర్తయింది. మొత్తం నిరోధించబడినవి ${facts.blockedReplayCount}."
                "ml-IN" -> "ഇരട്ടിപ്പ് തടയൽ പരിശോധന വിജയം. ആകെ തടഞ്ഞത് ${facts.blockedReplayCount}."
                "kn-IN" -> "ನಕಲಿ ಮರುಬಳಕೆ ತಡೆ ಪರಿಶೀಲನೆ ಯಶಸ್ವಿ. ಒಟ್ಟು ತಡೆಯಲಾದವು ${facts.blockedReplayCount}."
                else -> "Replay blocked verified. Total blocked replays: ${facts.blockedReplayCount}."
            }

            else -> localizedClarifyQuestion(lang, "")
        }
    }

    fun localizedAssetReturnAnswer(
        lang: String,
        assetTitle: String,
        principalProtected: Boolean,
        annualRatePct: Float,
        amountInr: Int,
        weeklyReturnInr: Int,
        monthlyReturnInr: Int,
        yearlyReturnInr: Int,
        floorInr: Int
    ): String {
        val rate = "%.1f".format(annualRatePct)
        val safetyNoteEn = if (principalProtected) {
            "Your capital never decreases (zero principal reduction; floor ₹$floorInr stays protected)."
        } else {
            "Market-linked value can fluctuate, while your protected floor ₹$floorInr stays untouched."
        }
        val safetyNoteTa = if (principalProtected) {
            "உங்கள் அசல் ஒருபோதும் குறையாது (பாதுகாக்கப்பட்ட அசல் ₹$floorInr பாதுகாப்பாக இருக்கும்)."
        } else {
            "தங்கம் மற்றும் சந்தை விலைகள் மாறக்கூடும்; உங்கள் பாதுகாக்கப்பட்ட அசல் ₹$floorInr தொடப்படாது."
        }
        return when (lang) {
            "ta-IN" -> "உங்கள் ₹$amountInr தொகையை $assetTitle திட்டத்தில் (ஆண்டுக்கு ~$rate%) முதலீடு செய்தால், மாதம் சுமார் ₹$monthlyReturnInr (வாரம் ~₹$weeklyReturnInr, ஆண்டுக்கு ~₹$yearlyReturnInr) கிடைக்கும். $safetyNoteTa"
            "hi-IN" -> "यदि आप ₹$amountInr को $assetTitle (लगभग $rate% वार्षिक) में लगाते हैं, तो अनुमानित मासिक आय ~₹$monthlyReturnInr (साप्ताहिक ~₹$weeklyReturnInr, वार्षिक ~₹$yearlyReturnInr) होगी। आपका सुरक्षित मूलधन ₹$floorInr सुरक्षित रहेगा।"
            "te-IN" -> "మీరు ₹$amountInr ను $assetTitle (సంవత్సరానికి ~$rate%) లో పెట్టుబడి పెడితే, నెలకు సుమారు ₹$monthlyReturnInr (వారానికి ~₹$weeklyReturnInr, సంవత్సరానికి ~₹$yearlyReturnInr) రావచ్చు. రక్షిత మూలధనం ₹$floorInr సురక్షితంగా ఉంటుంది."
            "ml-IN" -> "നിങ്ങളുടെ ₹$amountInr തുക $assetTitle (വാർഷികം ~$rate%) പദ്ധതിയിൽ നിക്ഷേപിച്ചാൽ, മാസം ഏകദേശം ₹$monthlyReturnInr (ആഴ്ചയിൽ ~₹$weeklyReturnInr, വർഷം ~₹$yearlyReturnInr) ലഭിക്കും. സംരക്ഷിത തുക ₹$floorInr സുരക്ഷിതമായിരിക്കും."
            "kn-IN" -> "ನೀವು ₹$amountInr ಅನ್ನು $assetTitle (ವಾರ್ಷಿಕ ~$rate%) ನಲ್ಲಿ ಹೂಡಿಕೆ ಮಾಡಿದರೆ, ತಿಂಗಳಿಗೆ ಸುಮಾರು ₹$monthlyReturnInr (ವಾರಕ್ಕೆ ~₹$weeklyReturnInr, ವರ್ಷಕ್ಕೆ ~₹$yearlyReturnInr) ದೊರೆಯುತ್ತದೆ. ಸುರಕ್ಷಿತ ಮೂಲಧನ ₹$floorInr ಸುರಕ್ಷಿತವಾಗಿರುತ್ತದೆ."
            else -> "Investing ₹$amountInr in $assetTitle (~$rate% p.a.) gives about ₹$monthlyReturnInr per month (₹$weeklyReturnInr/week, ₹$yearlyReturnInr/year). $safetyNoteEn"
        }
    }

    private fun normalizeBcp47(tag: String, fallback: String): String {
        val clean = tag.trim()
        return when (clean.lowercase(Locale.ROOT)) {
            "ta", "ta-in", "tamil" -> "ta-IN"
            "hi", "hi-in", "hindi" -> "hi-IN"
            "te", "te-in", "telugu" -> "te-IN"
            "ml", "ml-in", "malayalam" -> "ml-IN"
            "kn", "kn-in", "kannada" -> "kn-IN"
            "en", "en-in", "en-us", "english" -> "en-IN"
            else -> fallback
        }
    }

    private fun containsForbiddenTerms(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return Regex("0\\s*%\\s*risk").containsMatchIn(lower) || lower.contains("sandbox") || lower.contains("simulated")
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean =
        needles.any { haystack.contains(it) }

    companion object {
        fun localizedTabStrings(language: LanguageOption): VoiceTabStrings = when (language.bcp47) {
            "ta-IN" -> VoiceTabStrings(
                headerTitle = "குரல் உதவியாளர்",
                listeningLabel = "தமிழில் கேட்கிறது...",
                processingLabel = "தமிழில் செயலாக்குகிறது...",
                speakingNowLabel = "இப்போது பேசுகிறது",
                performingActionLabel = "செயல் நடைபெறுகிறது...",
                mobileLabel = "மொபைல்",
                watchLabel = "வாட்ச்",
                welcomePrompt = "மைக்ரோபோனைத் தட்டி தமிழில் பேசுங்கள். நீங்கள் பேசுவது இடது பக்கத்திலும், தமிழில் பதில் வலது பக்கத்திலும் வரும்.",
                typeHint = "தமிழில் தட்டச்சு செய்யவும்",
                proceedLabel = "தொடரவும்",
                cancelLabel = "ரத்து செய்",
                openPaymentsLabel = "பணம் செலுத்தத் திற",
                openInvestmentsLabel = "முதலீடுகளைத் திற",
                openVaultLabel = "வால்ட்டைத் திற",
                openDefaultLabel = "திற"
            )
            "hi-IN" -> VoiceTabStrings(
                headerTitle = "वॉयस असिस्टेंट",
                listeningLabel = "हिन्दी में सुन रहा है...",
                processingLabel = "हिन्दी में प्रक्रिया जारी...",
                speakingNowLabel = "सुन रहा है",
                performingActionLabel = "कार्य हो रहा है...",
                mobileLabel = "मोबाइल",
                watchLabel = "वॉच",
                welcomePrompt = "माइक दबाकर हिन्दी में बोलें। आपकी बात बाईं ओर और उत्तर दाईं ओर दिखेगा।",
                typeHint = "हिन्दी में लिखें",
                proceedLabel = "आगे बढ़ें",
                cancelLabel = "रद्द करें",
                openPaymentsLabel = "भुगतान खोलें",
                openInvestmentsLabel = "निवेश खोलें",
                openVaultLabel = "वॉल्ट खोलें",
                openDefaultLabel = "खोलें"
            )
            "te-IN" -> VoiceTabStrings(
                headerTitle = "వాయిస్ అసిస్టెంట్",
                listeningLabel = "తెలుగులో వింటోంది...",
                processingLabel = "తెలుగులో ప్రాసెస్ చేస్తోంది...",
                speakingNowLabel = "ఇప్పుడు మాట్లాడుతోంది",
                performingActionLabel = "చర్య జరుగుతోంది...",
                mobileLabel = "మొబైల్",
                watchLabel = "వాచ్",
                welcomePrompt = "మైక్ నొక్కి తెలుగులో మాట్లాడండి. మీ మాట ఎడమవైపు, సమాధానం కుడివైపు కనిపిస్తుంది.",
                typeHint = "తెలుగులో టైప్ చేయండి",
                proceedLabel = "కొనసాగించు",
                cancelLabel = "రద్దు చేయి",
                openPaymentsLabel = "చెల్లింపులు తెరువు",
                openInvestmentsLabel = "పెట్టుబడులు తెరువు",
                openVaultLabel = "వాల్ట్ తెరువు",
                openDefaultLabel = "తెరువు"
            )
            "ml-IN" -> VoiceTabStrings(
                headerTitle = "വോയ്‌സ് അസിസ്റ്റന്റ്",
                listeningLabel = "മലയാളത്തിൽ കേൾക്കുന്നു...",
                processingLabel = "മലയാളത്തിൽ പ്രോസസ്സ് ചെയ്യുന്നു...",
                speakingNowLabel = "ഇപ്പോൾ കേൾക്കുന്നു",
                performingActionLabel = "പ്രവർത്തനം നടക്കുന്നു...",
                mobileLabel = "മൊബൈൽ",
                watchLabel = "വാച്ച്",
                welcomePrompt = "മൈക്ക് അമർത്തി മലയാളത്തിൽ സംസാരിക്കൂ. നിങ്ങളുടെ വാക്കുകൾ ഇടത്തും മറുപടി വലത്തും കാണാം.",
                typeHint = "മലയാളത്തിൽ ടൈപ്പ് ചെയ്യുക",
                proceedLabel = "തുടരുക",
                cancelLabel = "റദ്ദാക്കുക",
                openPaymentsLabel = "പേയ്‌മെന്റ് തുറക്കുക",
                openInvestmentsLabel = "നിക്ഷേപങ്ങൾ തുറക്കുക",
                openVaultLabel = "വോൾട്ട് തുറക്കുക",
                openDefaultLabel = "തുറക്കുക"
            )
            "kn-IN" -> VoiceTabStrings(
                headerTitle = "ಧ್ವನಿ ಸಹಾಯಕ",
                listeningLabel = "ಕನ್ನಡದಲ್ಲಿ ಆಲಿಸುತ್ತಿದೆ...",
                processingLabel = "ಕನ್ನಡದಲ್ಲಿ ಪ್ರಕ್ರಿಯೆ ನಡೆಯುತ್ತಿದೆ...",
                speakingNowLabel = "ಈಗ ಆಲಿಸುತ್ತಿದೆ",
                performingActionLabel = "ಕ್ರಿಯೆ ನಡೆಯುತ್ತಿದೆ...",
                mobileLabel = "ಮೊಬೈಲ್",
                watchLabel = "ವಾಚ್",
                welcomePrompt = "ಮೈಕ್ ಒತ್ತಿ ಕನ್ನಡದಲ್ಲಿ ಮಾತನಾಡಿ. ನಿಮ್ಮ ಮಾತು ಎಡಭಾಗದಲ್ಲಿ ಮತ್ತು ಉತ್ತರ ಬಲಭಾಗದಲ್ಲಿ ಕಾಣಿಸುತ್ತದೆ.",
                typeHint = "ಕನ್ನಡದಲ್ಲಿ ಟೈಪ್ ಮಾಡಿ",
                proceedLabel = "ಮುಂದುವರಿಸಿ",
                cancelLabel = "ರದ್ದುಮಾಡಿ",
                openPaymentsLabel = "ಪಾವತಿ ತೆರೆಯಿರಿ",
                openInvestmentsLabel = "ಹೂಡಿಕೆ ತೆರೆಯಿರಿ",
                openVaultLabel = "ವಾಲ್ಟ್ ತೆರೆಯಿರಿ",
                openDefaultLabel = "ತೆರೆಯಿರಿ"
            )
            else -> VoiceTabStrings(
                headerTitle = "Voice assistant",
                listeningLabel = "Listening in ${language.displayName}...",
                processingLabel = "Processing in ${language.displayName}...",
                speakingNowLabel = "Speaking now",
                performingActionLabel = "Performing action...",
                mobileLabel = "Mobile",
                watchLabel = "Watch",
                welcomePrompt = "Tap the microphone and speak in ${language.displayName}. Your speech appears on the left and the reply in your language appears on the right.",
                typeHint = "Type in ${language.displayName}",
                proceedLabel = "Proceed",
                cancelLabel = "Cancel",
                openPaymentsLabel = "Open payments",
                openInvestmentsLabel = "Open investments",
                openVaultLabel = "Open vault",
                openDefaultLabel = "Open"
            )
        }
    }
}
