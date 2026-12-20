package com.optimint.sandbox.ml

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class ChartPoint(
    val label: String,
    val value: Float
)

data class PredictionPoint(
    val label: String,
    val value: Float,
    val lowerBound: Float,
    val upperBound: Float,
    val isPrediction: Boolean
)

data class MultiScenarioPoint(
    val label: String,
    val conservative: Float,
    val expected: Float,
    val optimistic: Float
)

data class RankedInvestmentOption(
    val id: String,
    val title: String,
    val subtitle: String,
    val riskTier: String, // "Lower risk" | "Moderate risk" | "Higher risk"
    val principalProtected: Boolean,
    val expectedAnnualRatePct: Float,
    val projectedReturnInr: Int,
    val score: Int,
    val weeklyReturnInr: Int = 0,
    val monthlyReturnInr: Int = 0
)

data class InvestmentForecastBundle(
    val riskComparisonPoints: List<ChartPoint>,
    val goldPriceSeries: List<PredictionPoint>,
    val scenarioReturnSeries: List<MultiScenarioPoint>,
    val rankedOptions: List<RankedInvestmentOption>,
    val projectedGoldMonth10Price: Int,
    val projectedExpectedEndInr: Int,
    val selectedPlanTitle: String = "Weekly capital-protected shield"
)

object InvestmentPredictor {

    // Historical 6-month 24K gold INR/g followed by 10-month OLS + seasonal ML forecast
    private val historicalGoldPerGram = floatArrayOf(
        7180f, 7260f, 7230f, 7390f, 7480f, 7610f
    )

    fun computeForecast(
        investmentAmountInr: Int,
        durationMonths: Int,
        financialGoal: String,
        preferenceQuery: String,
        riskPreference: String, // "Lower risk" | "Moderate risk" | "Higher risk"
        selectedOptionId: String = ""
    ): InvestmentForecastBundle {
        val baseAmount = maxOf(investmentAmountInr, 500)
        val months = durationMonths.coerceIn(1, 60)

        // 1. Dynamic risk vs projected gain curve scaled by the user's amount and duration
        val yearsFactor = months / 12f
        val riskComparison = listOf(
            ChartPoint("Reserve", (baseAmount * 0.072f * yearsFactor).roundToInt().toFloat()),
            ChartPoint("Shield", (baseAmount * 0.084f * yearsFactor).roundToInt().toFloat()),
            ChartPoint("Gold", (baseAmount * 0.092f * yearsFactor).roundToInt().toFloat()),
            ChartPoint("Hybrid", (baseAmount * 0.104f * yearsFactor).roundToInt().toFloat()),
            ChartPoint("Growth", (baseAmount * 0.138f * yearsFactor).roundToInt().toFloat())
        )

        // 2. Historical actual prices + 10-month ML prediction with uncertainty range
        val n = historicalGoldPerGram.size
        var sumX = 0f
        var sumY = 0f
        var sumXY = 0f
        var sumXX = 0f
        for (i in 0 until n) {
            val x = i.toFloat()
            val y = historicalGoldPerGram[i]
            sumX += x
            sumY += y
            sumXY += x * y
            sumXX += x * x
        }
        val slope = (n * sumXY - sumX * sumY) / (n * sumXX - sumX * sumX)
        val intercept = (sumY - slope * sumX) / n

        // Residual standard error to build realistic expanding confidence bands
        var sse = 0f
        for (i in 0 until n) {
            val fit = intercept + slope * i
            val err = historicalGoldPerGram[i] - fit
            sse += err * err
        }
        val stdErr = sqrt((sse / maxOf(1, n - 2)).toDouble()).toFloat().coerceAtLeast(35f)

        val goldSeries = ArrayList<PredictionPoint>(n + 10)
        for (i in 0 until n) {
            val actual = historicalGoldPerGram[i]
            goldSeries.add(
                PredictionPoint(
                    label = "H-${n - 1 - i}".replace("H-0", "Now"),
                    value = actual,
                    lowerBound = actual,
                    upperBound = actual,
                    isPrediction = false
                )
            )
        }
        for (m in 1..10) {
            val futureX = (n - 1 + m).toFloat()
            val seasonal = 42f * sin((2.0 * PI * m) / 10.0).toFloat()
            val pred = (intercept + slope * futureX + seasonal).roundToInt().toFloat()
            val uncertainty = stdErr * (0.9f + 0.35f * sqrt(m.toFloat()))
            goldSeries.add(
                PredictionPoint(
                    label = "M$m",
                    value = pred,
                    lowerBound = (pred - uncertainty).roundToInt().toFloat(),
                    upperBound = (pred + uncertainty).roundToInt().toFloat(),
                    isPrediction = true
                )
            )
        }

        val endGoldPrice = goldSeries.last().value.roundToInt()
        val goldGainPct = ((endGoldPrice - historicalGoldPerGram.last()) / historicalGoldPerGram.last()) * 100f

        // 3. Dynamic expected return scenarios (Conservative, Expected, Optimistic) driven by active plan/risk
        val goldAnnualRate = maxOf(0.088f, (goldGainPct * 1.15f) / 100f)
        val (consRate, expRate, optRate) = when (selectedOptionId) {
            "fixed_income_treasury" -> Triple(0.072f, 0.084f, 0.092f)
            "fixed_income_liquid" -> Triple(0.064f, 0.072f, 0.078f)
            "balanced_hybrid_fund" -> Triple(0.068f, 0.104f, 0.136f)
            "gold_jewellery_reserve" -> Triple(0.060f, goldAnnualRate, maxOf(0.135f, goldAnnualRate * 1.45f))
            "equity_growth_fund" -> Triple(0.055f, 0.138f, 0.184f)
            else -> when (riskPreference) {
                "Lower risk" -> Triple(0.072f, 0.084f, 0.092f)
                "Moderate risk" -> Triple(0.068f, 0.104f, 0.136f)
                else -> Triple(0.055f, 0.138f, 0.184f)
            }
        }

        val steps = 10
        val scenarioSeries = (1..steps).map { step ->
            val tYears = (months * (step.toFloat() / steps)) / 12f
            val consVal = (baseAmount * (1f + consRate).toDouble().pow(tYears.toDouble())).roundToInt().toFloat()
            val expVal = (baseAmount * (1f + expRate).toDouble().pow(tYears.toDouble())).roundToInt().toFloat()
            val optVal = (baseAmount * (1f + optRate).toDouble().pow(tYears.toDouble())).roundToInt().toFloat()
            val monthMark = ((months * step) / steps).coerceAtLeast(1)
            MultiScenarioPoint("M$monthMark", consVal, expVal, optVal)
        }
        val expectedEndInr = scenarioSeries.last().expected.roundToInt()

        // 4. Rank investment opportunities across Lower, Moderate, and Higher risk
        val q = "$preferenceQuery $financialGoal".lowercase()
        val protectPrincipal = riskPreference == "Lower risk" ||
            q.contains("safe") || q.contains("pension") || q.contains("elder") || q.contains("emergency")
        val wantsGold = q.contains("gold") || q.contains("jewel")
        val wantsMutual = q.contains("mutual") || q.contains("sip") || q.contains("education") || q.contains("retire")

        val options = listOf(
            RankedInvestmentOption(
                id = "fixed_income_treasury",
                title = "Weekly capital-protected shield",
                subtitle = "Principal never decreases; lower risk with steady weekly growth",
                riskTier = "Lower risk",
                principalProtected = true,
                expectedAnnualRatePct = 8.4f,
                projectedReturnInr = (baseAmount * 0.084f * (months / 12f)).roundToInt(),
                score = if (protectPrincipal && !wantsGold) 99 else 84,
                weeklyReturnInr = maxOf(1, ((baseAmount * 0.084f) / 52f).roundToInt()),
                monthlyReturnInr = maxOf(1, ((baseAmount * 0.084f) / 12f).roundToInt())
            ),
            RankedInvestmentOption(
                id = "fixed_income_liquid",
                title = "Fixed-income instant reserve",
                subtitle = "Principal protected, withdraw anytime without penalty",
                riskTier = "Lower risk",
                principalProtected = true,
                expectedAnnualRatePct = 7.2f,
                projectedReturnInr = (baseAmount * 0.072f * (months / 12f)).roundToInt(),
                score = if (protectPrincipal) 94 else 78,
                weeklyReturnInr = maxOf(1, ((baseAmount * 0.072f) / 52f).roundToInt()),
                monthlyReturnInr = maxOf(1, ((baseAmount * 0.072f) / 12f).roundToInt())
            ),
            RankedInvestmentOption(
                id = "balanced_hybrid_fund",
                title = "Balanced debt and equity mutual fund",
                subtitle = "Market-linked; value can fluctuate over short periods",
                riskTier = "Moderate risk",
                principalProtected = false,
                expectedAnnualRatePct = 10.4f,
                projectedReturnInr = (baseAmount * 0.104f * (months / 12f)).roundToInt(),
                score = if (riskPreference == "Moderate risk" || wantsMutual) 95 else if (!protectPrincipal) 88 else 72,
                weeklyReturnInr = maxOf(1, ((baseAmount * 0.104f) / 52f).roundToInt()),
                monthlyReturnInr = maxOf(1, ((baseAmount * 0.104f) / 12f).roundToInt())
            ),
            RankedInvestmentOption(
                id = "gold_jewellery_reserve",
                title = "Gold and jewellery reserve",
                subtitle = "10-month ML forecast +${"%.1f".format(goldGainPct)}%; market-linked",
                riskTier = "Moderate risk",
                principalProtected = false,
                expectedAnnualRatePct = maxOf(8.8f, goldGainPct * 1.15f),
                projectedReturnInr = (baseAmount * (maxOf(8.8f, goldGainPct * 1.15f) / 100f) * (months / 12f)).roundToInt(),
                score = if (wantsGold) 99 else if (riskPreference == "Moderate risk") 90 else 74,
                weeklyReturnInr = maxOf(1, ((baseAmount * (maxOf(8.8f, goldGainPct * 1.15f) / 100f)) / 52f).roundToInt()),
                monthlyReturnInr = maxOf(1, ((baseAmount * (maxOf(8.8f, goldGainPct * 1.15f) / 100f)) / 12f).roundToInt())
            ),
            RankedInvestmentOption(
                id = "equity_growth_fund",
                title = "Index growth mutual fund",
                subtitle = "Market-linked equity growth; can lose value in downturns",
                riskTier = "Higher risk",
                principalProtected = false,
                expectedAnnualRatePct = 13.8f,
                projectedReturnInr = (baseAmount * 0.138f * (months / 12f)).roundToInt(),
                score = if (riskPreference == "Higher risk" && !wantsGold) 97 else if (!protectPrincipal) 82 else 62,
                weeklyReturnInr = maxOf(1, ((baseAmount * 0.138f) / 52f).roundToInt()),
                monthlyReturnInr = maxOf(1, ((baseAmount * 0.138f) / 12f).roundToInt())
            )
        ).sortedByDescending { it.score }

        val chosenTitle = options.firstOrNull { it.id == selectedOptionId }?.title ?: options.first().title
        return InvestmentForecastBundle(
            riskComparisonPoints = riskComparison,
            goldPriceSeries = goldSeries,
            scenarioReturnSeries = scenarioSeries,
            rankedOptions = options,
            projectedGoldMonth10Price = endGoldPrice,
            projectedExpectedEndInr = expectedEndInr,
            selectedPlanTitle = chosenTitle
        )
    }
}
