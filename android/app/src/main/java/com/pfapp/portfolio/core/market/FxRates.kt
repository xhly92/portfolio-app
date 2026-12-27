package com.pfapp.portfolio.core.market

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private val FxMath = MathContext(34, RoundingMode.HALF_UP)

/**
 * 换算用的汇率组：每个字段都是「1 单位外币 = 多少人民币」。
 *
 * - [usdCny] / [hkdCny] 都由手机直连行情源取（腾讯外汇 + Frankfurter 兜底），存 [com.pfapp.portfolio.core.settings.SettingsStore]；
 * - CNY 恒为 1，所以「USD ↔ HKD」也走 CNY 中转，不必再单独拉一次美元兑港币；
 * - 少了哪条汇率，就用哪条不做跨币种换算（原样返回），绝不拿 1:1 硬凑。
 */
data class FxRates(
    val usdCny: BigDecimal = BigDecimal.ZERO,
    val hkdCny: BigDecimal = BigDecimal.ZERO,
) {
    /** 1 单位 [currency] 等于多少 CNY；拿不到这条汇率时返回 null。 */
    fun cnyPer(currency: String): BigDecimal? = when (currency.uppercase()) {
        "CNY" -> BigDecimal.ONE
        "USD" -> usdCny.takeIf { it.signum() > 0 }
        "HKD" -> hkdCny.takeIf { it.signum() > 0 }
        else -> null
    }

    /** 币种换算：缺汇率（或未知币种）时原样返回金额。 */
    fun convert(amount: BigDecimal, from: String, to: String): BigDecimal {
        val f = from.uppercase()
        val t = to.uppercase()
        if (f == t || amount.signum() == 0) return amount
        val fromRate = cnyPer(f) ?: return amount
        val toRate = cnyPer(t) ?: return amount
        if (toRate.signum() == 0) return amount
        val inCny = amount.multiply(fromRate, FxMath)
        return if (toRate.compareTo(BigDecimal.ONE) == 0) inCny else inCny.divide(toRate, FxMath)
    }

    val hasUsd: Boolean get() = usdCny.signum() > 0
    val hasHkd: Boolean get() = hkdCny.signum() > 0

    companion object {
        /** 一条汇率都没有：所有跨币种换算都退回原值（离线首次启动时的状态）。 */
        val NONE = FxRates()

        fun ofUsdCny(usdCny: BigDecimal): FxRates =
            FxRates(usdCny = usdCny.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO)
    }
}