package com.optimint.sandbox.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class UiTextCaseTest {

    @Test
    fun enforcesSentenceCaseOnAllCapsAndTitleCase() {
        assertEquals("Pay bill", "PAY BILL".toUiSentenceCase())
        assertEquals("Protected principal floor", "Protected Principal Floor".toUiSentenceCase())
        assertEquals("Replay blocked", "REPLAY BLOCKED".toUiSentenceCase())
    }

    @Test
    fun preservesLeadingCurrencySymbolsAndDigits() {
        assertEquals("₹500 Vault cash", "₹500 VAULT CASH".toUiSentenceCase())
        assertEquals("₹37 Offline transfer", "₹37 offline transfer".toUiSentenceCase())
        assertEquals("+₹1,000 Added", "+₹1,000 ADDED".toUiSentenceCase())
        assertEquals("30-Day notice", "30-Day Notice".toUiSentenceCase())
        assertEquals("90-Day lock", "90-Day Lock".toUiSentenceCase())
    }

    @Test
    fun formatsMixedAcronymsAndButtonLabelsToSentenceCase() {
        assertEquals("Ble gatt", "BLE GATT".toUiSentenceCase())
        assertEquals("Optibeam optical", "OptiBeam Optical".toUiSentenceCase())
        assertEquals("Pay via optimint", "Pay via OptiMint".toUiSentenceCase())
        assertEquals("Configured ••••", "Configured ••••".toUiSentenceCase())
        assertEquals("Instant withdrawal", "INSTANT WITHDRAWAL".toUiSentenceCase())
        assertEquals("Monthly payout", "Monthly Payout".toUiSentenceCase())
        assertEquals("Quarterly payout", "QUARTERLY PAYOUT".toUiSentenceCase())
        assertEquals("At maturity", "At Maturity".toUiSentenceCase())
    }

    @Test
    fun preservesBlankAndIndianScripts() {
        assertEquals("", "".toUiSentenceCase())
        assertEquals("   ", "   ".toUiSentenceCase())
        assertEquals("தமிழ்", "தமிழ்".toUiSentenceCase())
        assertEquals("வால்ட்டில் ₹500 சேர்", "வால்ட்டில் ₹500 சேர்".toUiSentenceCase())
        assertEquals("हिन्दी", "हिन्दी".toUiSentenceCase())
        assertEquals("తెలుగు", "తెలుగు".toUiSentenceCase())
        assertEquals("മലയാളം", "മലയാളം".toUiSentenceCase())
        assertEquals("ಕನ್ನಡ", "ಕನ್ನಡ".toUiSentenceCase())
    }
}
