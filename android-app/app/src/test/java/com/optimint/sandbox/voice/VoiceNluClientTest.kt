package com.optimint.sandbox.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNluClientTest {

    private val client = VoiceNluClient()

    private val sampleContext = VoiceContextSnapshot(
        activeLeafBalanceInr = 4850,
        protectedPrincipalFloorInr = 2000,
        investableSurplusInr = 2850,
        dueBills = listOf(
            DueBillSummary("bill-elec-01", "Electricity bill", 840, "2026-12-22", "Electricity"),
            DueBillSummary("bill-water-02", "Water bill", 240, "2026-12-24", "Water"),
            DueBillSummary("bill-net-04", "Internet bill", 699, "2026-12-27", "Internet")
        ),
        liquidityPreference = "Instant withdrawal",
        payoutPreference = "Quarterly payout",
        maxHopLimit = 5,
        isOnline = false
    )

    @Test
    fun wakeWordsStrippedCleanlyAcrossScripts() {
        assertEquals("balance evlo irukku", client.stripWakeWords("leo balance evlo irukku"))
        assertEquals("என் இருப்பு எவ்வளவு", client.stripWakeWords("லியோ, என் இருப்பு எவ்வளவு"))
        assertEquals("बैलेंस बताओ", client.stripWakeWords("लियो बैलेंस बताओ"))
        assertEquals("sync now", client.stripWakeWords("Hey Leo, sync now"))
    }

    @Test
    fun strictResponseSchemaIncludesAll13ActionsAndLiveContext() {
        val body = client.buildGenerateContentRequestBody(
            cleanedUtterance = "en balance evlo irukku",
            language = SUPPORTED_LANGUAGES.first(),
            context = sampleContext
        )
        val genConfig = body.getJSONObject("generationConfig")
        assertEquals("application/json", genConfig.getString("responseMimeType"))
        val schema = genConfig.getJSONObject("responseSchema")
        val props = schema.getJSONObject("properties")
        val actionEnum = props.getJSONObject("action").getJSONArray("enum")
        val enumList = List(actionEnum.length()) { actionEnum.getString(it) }
        assertEquals(ALL_TOOL_ACTIONS, enumList)

        val promptText = body.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        assertTrue(promptText.contains("\"active_leaf_balance_inr\":4850"))
        assertTrue(promptText.contains("\"protected_principal_floor_inr\":2000"))
        assertTrue(promptText.contains("\"investable_surplus_inr\":2850"))
        assertTrue(promptText.contains("\"max_hop_limit\":5"))
        assertTrue(promptText.contains("bill-elec-01"))
    }

    @Test
    fun postExecutionReplyReplacesPlaceholdersWithExactRoomNumbers() {
        val json = """
            {
              "action": "CHECK_BALANCE",
              "detected_language": "ta-IN",
              "english_transcript": "Check my vault balance",
              "spoken_reply": "உங்கள் இருப்பு ₹{balance}. பாதுகாக்கப்பட்ட அசல் ₹{floor}, உபரி ₹{surplus}."
            }
        """.trimIndent()
        val parsed = client.parseNluResponseJson(json, "லியோ இருப்பு எவ்வளவு", "இருப்பு எவ்வளவு", SUPPORTED_LANGUAGES[1], true)
        val verified = client.reconcileSpokenReply(
            parsed.nativeReply,
            parsed.detectedLanguage,
            ExecutionFacts(
                action = "CHECK_BALANCE",
                balanceInr = 4913,
                floorInr = 2500,
                surplusInr = 2413
            )
        )
        assertTrue(verified.contains("4913"))
        assertTrue(verified.contains("2500"))
        assertTrue(verified.contains("2413"))
    }

    @Test
    fun offlineCheckBalanceAcrossTamilTanglishHindiAndEnglish() {
        val tamil = client.interpretMultilingualVoice("லியோ என் வால்ட் இருப்பு எவ்வளவு", SUPPORTED_LANGUAGES.first(), sampleContext, "", "")
        assertEquals("CHECK_BALANCE", tamil.action)
        assertEquals("ta-IN", tamil.detectedLanguage)

        val tanglish = client.interpretMultilingualVoice("leo en balance evlo irukku", SUPPORTED_LANGUAGES.first(), sampleContext, "", "")
        assertEquals("CHECK_BALANCE", tanglish.action)
        assertEquals("ta-IN", tanglish.detectedLanguage)

        val hindi = client.interpretMultilingualVoice("लियो मेरा बैलेंस कितना है", SUPPORTED_LANGUAGES.first(), sampleContext, "", "")
        assertEquals("CHECK_BALANCE", hindi.action)
        assertEquals("hi-IN", hindi.detectedLanguage)

        val eng = client.interpretMultilingualVoice("check balance", SUPPORTED_LANGUAGES.first(), sampleContext, "", "")
        assertEquals("CHECK_BALANCE", eng.action)
        assertEquals("en-IN", eng.detectedLanguage)
    }

    @Test
    fun offlineMintOptiBeamBleAndScannerRoutes() {
        val mintTamil = client.parseOfflineMultilingual("வால்ட்டில் ₹500 சேர்", context = sampleContext)
        assertEquals("MINT_VAULT_CASH", mintTamil.action)
        assertEquals(500, mintTamil.amountInr)
        assertEquals("ta-IN", mintTamil.detectedLanguage)

        val sendTanglish = client.parseOfflineMultilingual("leo ₹37 anuppu to conductor", context = sampleContext)
        assertEquals("OPTIBEAM_SEND", sendTanglish.action)
        assertEquals(37, sendTanglish.amountInr)
        assertEquals("conductor", sendTanglish.hopLabel)

        val bleTamil = client.parseOfflineMultilingual("ப்ளூடூத் மூலம் ₹45 அனுப்பு", context = sampleContext)
        assertEquals("BLE_SEND", bleTamil.action)
        assertEquals(45, bleTamil.amountInr)

        val scanOpt = client.parseOfflineMultilingual("open receive scanner", context = sampleContext)
        assertEquals("OPEN_RECEIVE_SCANNER", scanOpt.action)
        assertEquals("OPTICAL", scanOpt.transport)

        val scanBle = client.parseOfflineMultilingual("open bluetooth scan", context = sampleContext)
        assertEquals("OPEN_RECEIVE_SCANNER", scanBle.action)
        assertEquals("BLE", scanBle.transport)
    }

    @Test
    fun offlineBillCreateListAndCrossScriptPayMatch() {
        val createTanglish = client.parseOfflineMultilingual("leo internet bill ₹699 podu", context = sampleContext)
        assertEquals("CREATE_BILL", createTanglish.action)
        assertEquals(699, createTanglish.amountInr)
        assertEquals("Internet", createTanglish.billerTag)

        val listTamil = client.parseOfflineMultilingual("நிலுவை பில்கள் காட்டு", context = sampleContext)
        assertEquals("LIST_DUE_BILLS", listTamil.action)
        assertEquals("ta-IN", listTamil.detectedLanguage)

        val payTanglish = client.parseOfflineMultilingual("minsaaram bill kattu", context = sampleContext)
        assertEquals("PAY_BILL", payTanglish.action)
        assertEquals("bill-elec-01", payTanglish.itemId)

        val payTamil = client.parseOfflineMultilingual("மின்சார பில் செலுத்து", context = sampleContext)
        assertEquals("PAY_BILL", payTamil.action)
        assertEquals("bill-elec-01", payTamil.itemId)
    }

    @Test
    fun offlinePrincipalFloorInvestSyncAndReplayGuardRoutes() {
        val floorCmd = client.parseOfflineMultilingual("பாதுகாக்க அசல் வரம்பு ₹3000 வை", context = sampleContext)
        assertEquals("SET_PRINCIPAL_FLOOR", floorCmd.action)
        assertEquals(3000, floorCmd.protectedFloorInr)

        val investCmd = client.parseOfflineMultilingual("invest idle surplus instant monthly", context = sampleContext)
        assertEquals("INVEST_IDLE_SURPLUS", investCmd.action)
        assertEquals("Instant withdrawal", investCmd.liquidityPreference)
        assertEquals("Monthly payout", investCmd.payoutPreference)

        val tanglishInvestCmd = client.parseOfflineMultilingual("ennoda balance amount ah low risk plan edhula aachu invest panniru, leo", context = sampleContext)
        assertEquals("INVEST_IDLE_SURPLUS", tanglishInvestCmd.action)
        assertEquals("ta-IN", tanglishInvestCmd.detectedLanguage)
        assertEquals("Lower risk", tanglishInvestCmd.riskPreference)

        // When surplus is 0, reconciled reply refuses without touching protected floor.
        val zeroSurplusReply = client.reconcileSpokenReply(
            "",
            "en-IN",
            ExecutionFacts(action = "INVEST_IDLE_SURPLUS", balanceInr = 2000, floorInr = 2000, surplusInr = 0)
        )
        assertTrue(zeroSurplusReply.contains("2000"))
        assertTrue(zeroSurplusReply.contains("untouched", ignoreCase = true))

        val syncTanglish = client.parseOfflineMultilingual("leo sync pannu", context = sampleContext)
        assertEquals("SYNC_NOW", syncTanglish.action)

        val replayEng = client.parseOfflineMultilingual("test replay guard", context = sampleContext)
        assertEquals("TEST_REPLAY_GUARD", replayEng.action)
    }

    @Test
    fun missingRequiredArgumentReturnsClarifyInsteadOfGuessing() {
        val sendNoAmt = client.parseOfflineMultilingual("send money via optibeam", context = sampleContext)
        assertEquals("CLARIFY", sendNoAmt.action)
        assertEquals("amount_inr", sendNoAmt.missingField)
        assertFalse(sendNoAmt.nativeReply.isBlank())

        val mintNoAmt = client.parseOfflineMultilingual("வால்ட் பணம் ஏற்று", context = sampleContext)
        assertEquals("CLARIFY", mintNoAmt.action)
        assertEquals("ta-IN", mintNoAmt.detectedLanguage)

        val floorNoAmt = client.parseOfflineMultilingual("set principal floor", context = sampleContext)
        assertEquals("CLARIFY", floorNoAmt.action)
        assertEquals("protected_floor_inr", floorNoAmt.missingField)

        // Also validate parseNluResponseJson downgrades missing amount to CLARIFY
        val incompleteCloudJson = """
            {
              "action": "MINT_VAULT_CASH",
              "detected_language": "ta-IN",
              "english_transcript": "Load cash into vault",
              "amount_inr": null,
              "spoken_reply": ""
            }
        """.trimIndent()
        val downgraded = client.parseNluResponseJson(incompleteCloudJson, "லியோ பணம் சேர்", "பணம் சேர்", SUPPORTED_LANGUAGES[1], true)
        assertEquals("CLARIFY", downgraded.action)
        assertEquals("amount_inr", downgraded.missingField)
    }

    @Test
    fun allSixLanguagesReplyStrictlyInNativeScriptWithoutEnglishFallback() {
        val sampleFacts = ExecutionFacts(
            action = "INVEST_IDLE_SURPLUS",
            balanceInr = 4850,
            floorInr = 2000,
            surplusInr = 2850
        )
        val taReply = client.reconcileSpokenReply("", "ta-IN", sampleFacts)
        val hiReply = client.reconcileSpokenReply("", "hi-IN", sampleFacts)
        val teReply = client.reconcileSpokenReply("", "te-IN", sampleFacts)
        val mlReply = client.reconcileSpokenReply("", "ml-IN", sampleFacts)
        val knReply = client.reconcileSpokenReply("", "kn-IN", sampleFacts)

        assertTrue(taReply.contains("2850") && !taReply.contains("Prepared"))
        assertTrue(hiReply.contains("2850") && !hiReply.contains("Prepared"))
        assertTrue(teReply.contains("2850") && !teReply.contains("Prepared"))
        assertTrue(mlReply.contains("2850") && !mlReply.contains("Prepared"))
        assertTrue(knReply.contains("2850") && !knReply.contains("Prepared"))

        assertFalse(client.localizedErrorReply("ta-IN", "INSUFFICIENT_BALANCE", 100, 500).contains("Insufficient"))
        assertFalse(client.localizedErrorReply("te-IN", "HOP_LIMIT_EXCEEDED").contains("Hop limit"))
        assertFalse(client.localizedErrorReply("ml-IN", "REPLAY_DUPLICATE").contains("Duplicate"))
        assertFalse(client.localizedErrorReply("kn-IN", "INVALID_MINT_AMOUNT").contains("Enter"))
    }

    @Test
    fun stagedConfigureExplainAgreeProceedFlowWorksAcrossLanguages() {
        val customInvest = client.parseOfflineMultilingual(
            "invest my capital with low risk and get more return for 24 months",
            context = sampleContext
        )
        assertEquals("INVEST_IDLE_SURPLUS", customInvest.action)
        assertEquals("Lower risk", customInvest.riskPreference)
        assertEquals(24, customInvest.durationMonths)
        assertEquals(null, customInvest.amountInr)

        val proposalTa = client.localizedInvestmentProposalReply(
            lang = "ta-IN",
            planTitle = "Fixed-income capital shield",
            riskTier = "Lower risk",
            annualRatePct = 7.1f,
            amountInr = 2850,
            durationMonths = 24,
            projectedReturnInr = 405,
            floorInr = 2000
        )
        assertTrue(proposalTa.contains("2850") && proposalTa.contains("24") && proposalTa.contains("தொடரவும்"))

        val stagedCtx = sampleContext.copy(pendingOperationSummary = "Fixed-income capital shield ₹2850 (24 m)")
        assertEquals("CONFIRM_PENDING", client.parseOfflineMultilingual("proceed", context = stagedCtx).action)
        assertEquals("CONFIRM_PENDING", client.parseOfflineMultilingual("தொடரவும்", context = stagedCtx).action)
        assertEquals("CONFIRM_PENDING", client.parseOfflineMultilingual("हाँ आगे बढ़ो", context = stagedCtx).action)
        assertEquals("CANCEL_PENDING", client.parseOfflineMultilingual("cancel", context = stagedCtx).action)
        assertEquals("CANCEL_PENDING", client.parseOfflineMultilingual("வேண்டாம்", context = stagedCtx).action)
    }

    @Test
    fun answersGoldMonthlyAndWeeklyWhatIfQueriesInNativeLanguage() {
        val jewelQuery = client.parseOfflineMultilingual(
            "ennoda amount a jewel la invest pannuna evalo enaku monthly kedaikum",
            context = sampleContext
        )
        assertEquals("ANSWER_FINANCIAL_QUESTION", jewelQuery.action)
        assertEquals("ta-IN", jewelQuery.detectedLanguage)

        val weeklyQuery = client.parseOfflineMultilingual(
            "how much weekly return on ₹5000",
            context = sampleContext
        )
        assertEquals("ANSWER_FINANCIAL_QUESTION", weeklyQuery.action)
        assertEquals(5000, weeklyQuery.amountInr)

        val tamilJewelReply = client.localizedAssetReturnAnswer(
            lang = "ta-IN",
            assetTitle = "Gold and jewellery reserve",
            principalProtected = false,
            annualRatePct = 9.2f,
            amountInr = 2850,
            weeklyReturnInr = 5,
            monthlyReturnInr = 22,
            yearlyReturnInr = 262,
            floorInr = 2000
        )
        assertTrue(tamilJewelReply.contains("2850") && tamilJewelReply.contains("22") && tamilJewelReply.contains("மாதம்"))

        val forecast = com.optimint.sandbox.ml.InvestmentPredictor.computeForecast(
            investmentAmountInr = 2850,
            durationMonths = 12,
            financialGoal = "Elder weekly growth",
            preferenceQuery = "safe elder capital shield",
            riskPreference = "Lower risk"
        )
        val top = forecast.rankedOptions.first()
        assertEquals("Weekly capital-protected shield", top.title)
        assertTrue(top.principalProtected)
        assertTrue(top.weeklyReturnInr > 0 && top.monthlyReturnInr > 0)

        val eqForecast = com.optimint.sandbox.ml.InvestmentPredictor.computeForecast(
            investmentAmountInr = 10000,
            durationMonths = 24,
            financialGoal = "Long term",
            preferenceQuery = "growth",
            riskPreference = "Higher risk",
            selectedOptionId = "equity_growth_fund"
        )
        assertEquals("Index growth mutual fund", eqForecast.selectedPlanTitle)
        assertTrue(eqForecast.projectedExpectedEndInr > forecast.projectedExpectedEndInr)
        assertTrue(eqForecast.riskComparisonPoints.last().value > forecast.riskComparisonPoints.last().value)

        val taUi = VoiceNluClient.localizedTabStrings(SUPPORTED_LANGUAGES[1])
        assertEquals("குரல் உதவியாளர்", taUi.headerTitle)
        assertEquals("தொடரவும்", taUi.proceedLabel)
        assertEquals("தமிழில் தட்டச்சு செய்யவும்", taUi.typeHint)
    }
}
