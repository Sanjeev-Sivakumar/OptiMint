package com.optimint.sandbox.data

import android.content.Context
import com.optimint.sandbox.BuildConfig
import com.optimint.sandbox.crypto.TeeKeystoreVault

class OptiMintPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "optimint_sandbox_prefs",
        Context.MODE_PRIVATE
    )

    var apiBaseUrl: String
        get() = prefs.getString(KEY_API_BASE_URL, BuildConfig.API_BASE_URL)
            ?.trim()
            ?.trimEnd('/')
            ?.ifBlank { BuildConfig.API_BASE_URL }
            ?: BuildConfig.API_BASE_URL
        set(value) {
            prefs.edit().putString(KEY_API_BASE_URL, value.trim().trimEnd('/')).apply()
        }

    var nluToken: String
        get() = prefs.getString(KEY_NLU_TOKEN, BuildConfig.NLU_ENGINE_TOKEN)
            ?.trim()
            ?.ifBlank { BuildConfig.NLU_ENGINE_TOKEN }
            ?: BuildConfig.NLU_ENGINE_TOKEN
        set(value) {
            prefs.edit().putString(KEY_NLU_TOKEN, value.trim()).apply()
        }

    var nluEndpoint: String
        get() = prefs.getString(KEY_NLU_ENDPOINT, BuildConfig.NLU_ENGINE_ENDPOINT)
            ?.trim()
            ?.ifBlank { BuildConfig.NLU_ENGINE_ENDPOINT }
            ?: BuildConfig.NLU_ENGINE_ENDPOINT
        set(value) {
            prefs.edit().putString(KEY_NLU_ENDPOINT, value.trim()).apply()
        }

    var holderId: String
        get() {
            val existing = prefs.getString(KEY_HOLDER_ID, null)?.trim()
            if (!existing.isNullOrBlank()) return existing
            val derived = "holder-" + TeeKeystoreVault.sha256Hex(
                TeeKeystoreVault.getHolderPublicKeyPem()
            ).take(8)
            prefs.edit().putString(KEY_HOLDER_ID, derived).apply()
            return derived
        }
        set(value) {
            prefs.edit().putString(KEY_HOLDER_ID, value.trim()).apply()
        }

    var demoSeeded: Boolean
        get() = prefs.getBoolean(KEY_DEMO_SEEDED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DEMO_SEEDED, value).apply()
        }

    var liquidityPreference: String
        get() = prefs.getString(KEY_LIQUIDITY_PREF, "Instant withdrawal") ?: "Instant withdrawal"
        set(value) {
            prefs.edit().putString(KEY_LIQUIDITY_PREF, value.trim()).apply()
        }

    var payoutPreference: String
        get() = prefs.getString(KEY_PAYOUT_PREF, "Weekly payout") ?: "Weekly payout"
        set(value) {
            prefs.edit().putString(KEY_PAYOUT_PREF, value.trim()).apply()
        }

    var selectedLanguageCode: String
        get() = prefs.getString(KEY_SELECTED_LANG, "en-IN") ?: "en-IN"
        set(value) {
            prefs.edit().putString(KEY_SELECTED_LANG, value.trim().ifBlank { "en-IN" }).apply()
        }

    companion object {
        private const val KEY_API_BASE_URL = "api_base_url"
        private const val KEY_NLU_TOKEN = "nlu_engine_token"
        private const val KEY_NLU_ENDPOINT = "nlu_engine_endpoint"
        private const val KEY_HOLDER_ID = "holder_id"
        private const val KEY_DEMO_SEEDED = "demo_seeded_v4"
        private const val KEY_LIQUIDITY_PREF = "liquidity_pref"
        private const val KEY_PAYOUT_PREF = "payout_pref"
        private const val KEY_SELECTED_LANG = "selected_voice_lang"
    }
}
