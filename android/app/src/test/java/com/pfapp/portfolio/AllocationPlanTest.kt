package com.pfapp.portfolio

import com.pfapp.portfolio.domain.model.FamilyAssetCategorySummary
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.feature.familyasset.AllocationCalculator
import com.pfapp.portfolio.feature.familyasset.AllocationPlans
import com.pfapp.portfolio.feature.familyasset.AllocBucket
import com.pfapp.portfolio.feature.familyasset.GapState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** 资产配置对标（展示层纯计算）的回归测试 */
class AllocationPlanTest {

    private fun cat(key: String, value: String, liability: Boolean = false) = FamilyAssetCategorySummary(
        key = key,
        label = key,
        value = BigDecimal(value),
        weight = BigDecimal.ZERO,
        count = 1,
        isAuto = key == "investment",
        isLiability = liability,
    )

    private fun summary(
        cash: String,
        investment: String,
        other: String = "0",
        fixed: String = "0",
    ): FamilyAssetSummary {
        val cashD = BigDecimal(cash)
        val invD = BigDecimal(investment)
        val otherD = BigDecimal(other)
        val fixedD = BigDecimal(fixed)
        val total = cashD + invD + otherD + fixedD
        return FamilyAssetSummary(
            currency = "CNY",
            totalAssets = total,
            totalLiabilities = BigDecimal.ZERO,
            netWorth = total,
            debtRatio = BigDecimal.ZERO,
            monthDelta = null,
            monthDeltaPct = null,
            monthLabel = "2026-12",
            updatedAt = null,
            investmentValue = invD,
            investmentPortfoliosCount = 1,
            categories = listOf(
                cat("cash", cash),
                cat("fixed", fixed),
                cat("investment", investment),
                cat("other", other),
            ),
            items = emptyList(),
            hintBigAssetWithoutLiability = false,
        )
    }

    @Test
    fun `真实账户结构给出缺口与超标`() {
        val result = AllocationCalculator.compute(
            summary(cash = "705000", investment = "668079.78"),
            AllocationPlans.byId("balanced"),
        )
        assertFalse(result.isEmpty)
        assertEquals(0, BigDecimal("1373079.78").compareTo(result.base))

        val cashRow = result.rows.first { it.bucket == AllocBucket.CASH }
        assertEquals(GapState.OVER, cashRow.state)
        assertEquals(51.3, (cashRow.currentPct * 10).toInt() / 10.0, 0.05)
        // 超出的金额：705000 - 15% * base = 49.9 万
        assertEquals(0, BigDecimal("499038.03").compareTo(cashRow.gapCny.abs().setScale(2, java.math.RoundingMode.HALF_UP)))

        val fixedRow = result.rows.first { it.bucket == AllocBucket.FIXED }
        assertEquals(GapState.UNDER, fixedRow.state)
        assertEquals(0, BigDecimal("480577.92").compareTo(fixedRow.gapCny.setScale(2, java.math.RoundingMode.HALF_UP)))

        val equityRow = result.rows.first { it.bucket == AllocBucket.EQUITY }
        assertEquals(GapState.ON_TARGET, equityRow.state)

        assertTrue(result.headline.contains("偏高"))
        assertTrue(result.advice.isNotEmpty())
    }

    @Test
    fun `大件资产与负债不参与对标`() {
        val s = summary(cash = "100000", investment = "100000").copy(
            categories = listOf(
                cat("cash", "100000"),
                cat("investment", "100000"),
                cat("big_asset", "3000000"),
                cat("liability", "500000", liability = true),
            ),
        )
        val result = AllocationCalculator.compute(s, AllocationPlans.byId("balanced"))
        // 只按 20 万可配置资产做分母
        assertEquals(0, BigDecimal("200000").compareTo(result.base))
        assertEquals(50.0, result.rows.first { it.bucket == AllocBucket.CASH }.currentPct, 0.01)
    }

    @Test
    fun `没有可配置资产时给出空状态`() {
        val s = summary(cash = "0", investment = "0").copy(categories = emptyList())
        val result = AllocationCalculator.compute(s, AllocationPlans.default)
        assertTrue(result.isEmpty)
        assertTrue(result.rows.isEmpty())
    }

    @Test
    fun `固收分类单独计入固收档`() {
        // 固收 48.1 万记在 fixed 里，正好补上稳健平衡的缺口
        val result = AllocationCalculator.compute(
            summary(cash = "705000", investment = "668079.78", fixed = "481000"),
            AllocationPlans.byId("balanced"),
        )
        val fixedRow = result.rows.first { it.bucket == AllocBucket.FIXED }
        assertEquals(0, BigDecimal("481000").compareTo(fixedRow.currentCny))

        // 「其他资产」（other）不再被当成固收
        val otherOnly = AllocationCalculator.compute(
            summary(cash = "100000", investment = "100000", other = "500000"),
            AllocationPlans.byId("balanced"),
        )
        val fixedZero = otherOnly.rows.first { it.bucket == AllocBucket.FIXED }
        assertEquals(0, BigDecimal.ZERO.compareTo(fixedZero.currentCny))
    }

    @Test
    fun `模板目标占比合计为 100`() {
        AllocationPlans.presets.forEach { p ->
            assertEquals("${p.id} 占比不等于 100", 100, p.cash + p.fixed + p.equity)
        }
    }
}