package com.pfapp.portfolio.data.local.portfolio

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * 组合现金的纯计算（不依赖 Room / Android，方便 JVM 单测锁口径）。
 *
 * 口径：
 * - 每个投资组合自带一笔现金（币种 = 组合基准币种），**不落存储字段，按现金流水实时汇总**，
 *   所以改 / 删分红流水后余额自动跟着变，不会出现「流水改了、余额还是旧的」；
 * - 现金 = Σ 分红到账（分红金额 − 费用）+ Σ 存入 − Σ 取出；
 * - 现金只影响「主数字（持仓市值 + 现金）」与家庭资产镜像条目；
 *   **已实现盈亏、累计总收益、今日盈亏的公式不变**（仍按持仓口径），避免同一笔分红被算两次。
 */
object PortfolioCashCalc {

    /** 现金流水三种来源；分红现金到账的行带 `txId` 指回 `local_transactions.id`。 */
    const val KIND_DIVIDEND = "DIVIDEND"
    const val KIND_DEPOSIT = "DEPOSIT"
    const val KIND_WITHDRAW = "WITHDRAW"

    val KINDS = listOf(KIND_DIVIDEND, KIND_DEPOSIT, KIND_WITHDRAW)

    /** 分红去向（存在 `local_transactions.dividendMode`）。 */
    const val MODE_CASH = "CASH"
    const val MODE_REINVEST = "REINVEST"

    fun kindLabel(kind: String): String = when (kind) {
        KIND_DIVIDEND -> "分红存入"
        KIND_DEPOSIT -> "存入"
        KIND_WITHDRAW -> "取出"
        else -> kind
    }

    /** 一条现金流水（数值已解析；金额恒为正数，方向由 [kind] 决定）。 */
    data class CashTx(
        val id: String = "",
        val kind: String,
        val amount: BigDecimal = BigDecimal.ZERO,
        val tradeDate: String = "",
        val note: String? = null,
        val txId: String? = null,
        val currency: String = "",
        val createdAt: String? = null,
    )

    private val MC = MathContext(34, RoundingMode.HALF_UP)

    private fun q6(v: BigDecimal): BigDecimal = v.setScale(6, RoundingMode.HALF_UP)

    /** 单条对余额的影响：存入 / 分红到账为正，取出为负。 */
    fun delta(tx: CashTx): BigDecimal = when (tx.kind) {
        KIND_WITHDRAW -> tx.amount.negate()
        else -> tx.amount
    }

    /** 组合现金余额（同币种直接相加）。 */
    fun balance(txs: List<CashTx>): BigDecimal =
        q6(txs.fold(BigDecimal.ZERO) { acc, t -> acc.add(delta(t), MC) })

    /** 现金明细页顶部卡片用的汇总。 */
    data class Summary(
        val balance: BigDecimal = BigDecimal.ZERO,
        /** 分红现金到账累计 */
        val dividendIn: BigDecimal = BigDecimal.ZERO,
        /** 手动存入累计 */
        val deposited: BigDecimal = BigDecimal.ZERO,
        /** 手动取出累计 */
        val withdrawn: BigDecimal = BigDecimal.ZERO,
        val count: Int = 0,
    )

    fun summarize(txs: List<CashTx>): Summary {
        var dividend = BigDecimal.ZERO
        var deposit = BigDecimal.ZERO
        var withdraw = BigDecimal.ZERO
        txs.forEach { t ->
            when (t.kind) {
                KIND_DIVIDEND -> dividend = dividend.add(t.amount, MC)
                KIND_DEPOSIT -> deposit = deposit.add(t.amount, MC)
                KIND_WITHDRAW -> withdraw = withdraw.add(t.amount, MC)
            }
        }
        return Summary(
            balance = balance(txs),
            dividendIn = q6(dividend),
            deposited = q6(deposit),
            withdrawn = q6(withdraw),
            count = txs.size,
        )
    }

    /** 取出一笔后余额不能为负：金额必须为正且不超过当前余额。 */
    fun canWithdraw(txs: List<CashTx>, amount: BigDecimal): Boolean =
        amount.signum() > 0 && balance(txs) >= amount

    /** 分红现金到账净额 = 金额 − 费用（不小于 0）。 */
    fun dividendNet(amount: BigDecimal, fee: BigDecimal): BigDecimal {
        val net = amount.subtract(fee, MC)
        return if (net.signum() < 0) BigDecimal.ZERO else q6(net)
    }

    /** 分红再投资（DRIP）可买股数 = 净额 ÷ 成交价（6 位小数）；价格无效时返回 0。 */
    fun reinvestQuantity(netAmount: BigDecimal, price: BigDecimal): BigDecimal =
        if (price.signum() <= 0 || netAmount.signum() <= 0) BigDecimal.ZERO
        else netAmount.divide(price, 6, RoundingMode.HALF_UP)
}