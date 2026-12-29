package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.domain.model.TransactionDraft
import com.pfapp.portfolio.domain.model.TransactionsPage
import com.pfapp.portfolio.domain.repository.LedgerRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 记账与收益：交易流水全部落本机 Room，结算后物化回持仓与组合已实现盈亏，
 * 所以首页 / 资产页 / 快照都不需要改口径，`LocalCalc` 读到的就是最新结果。
 */
@Singleton
class LedgerRepositoryImpl @Inject constructor(
    private val localStore: LocalStore,
    private val settingsStore: SettingsStore,
    private val localSnapshots: LocalSnapshots,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : LedgerRepository {

    /** 最后一次已知的汇率组（USD/CNY + HKD/CNY）；没有就留 0（不换算，也不放大数字） */
    private suspend fun fxRates(): FxRates = FxRates(
        usdCny = runCatching { settingsStore.lastFxUsdCny()?.toBigDecimalOrNull() }
            .getOrNull()
            ?.takeIf { it.signum() > 0 }
            ?: BigDecimal.ZERO,
        hkdCny = runCatching { settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() }
            .getOrNull()
            ?.takeIf { it.signum() > 0 }
            ?: BigDecimal.ZERO,
    )

    override suspend fun transactionsPage(portfolioId: String): TransactionsPage = withContext(io) {
        localStore.transactionsPage(portfolioId, fxRates())
    }

    override suspend fun recordTransaction(
        portfolioId: String,
        symbolKey: String,
        draft: TransactionDraft,
        assetName: String?,
        assetType: String?,
        assetPrice: BigDecimal?,
    ) =
        withContext(io) {
            localStore.addTransaction(
                portfolioId = portfolioId,
                symbolKey = symbolKey,
                side = draft.side,
                tradeDate = draft.tradeDate,
                quantity = draft.quantity,
                price = draft.price,
                amount = draft.amount,
                fee = draft.fee,
                note = draft.note,
                fx = fxRates(),
                assetName = assetName,
                assetType = assetType,
                assetPrice = assetPrice,
                dividendMode = draft.dividendMode,
                reinvestPrice = draft.reinvestPrice,
            )
            runCatching { localSnapshots.refreshToday(fxRates()) }
            dataChangeBus.notifyChanged()
        }

    override suspend fun updateTransaction(id: String, draft: TransactionDraft) = withContext(io) {
        val ok = localStore.updateTransaction(
            id = id,
            side = draft.side,
            tradeDate = draft.tradeDate,
            quantity = draft.quantity,
            price = draft.price,
            amount = draft.amount,
            fee = draft.fee,
            note = draft.note,
            fx = fxRates(),
            dividendMode = draft.dividendMode,
            reinvestPrice = draft.reinvestPrice,
        )
        runCatching { localSnapshots.refreshToday(fxRates()) }
        dataChangeBus.notifyChanged()
        if (!ok) throw com.pfapp.portfolio.core.network.AppError.NotFound("这笔流水已不存在，或被并入期初，不能修改")
    }

    override suspend fun deleteTransaction(id: String) = withContext(io) {
        localStore.deleteTransaction(id, fxRates())
        runCatching { localSnapshots.refreshToday(fxRates()) }
        dataChangeBus.notifyChanged()
    }

    override suspend fun undoDeleteTransaction(id: String): Boolean = withContext(io) {
        val ok = localStore.undoDeleteTransaction(id, fxRates())
        if (ok) {
            runCatching { localSnapshots.refreshToday(fxRates()) }
            dataChangeBus.notifyChanged()
        }
        ok
    }

    override suspend fun setLedgerOpening(portfolioId: String, realized: BigDecimal) = withContext(io) {
        localStore.setPortfolioOpeningRealized(portfolioId, realized, fxRates())
        runCatching { localSnapshots.refreshToday(fxRates()) }
        dataChangeBus.notifyChanged()
    }

    override suspend fun cashPage(portfolioId: String) = withContext(io) {
        localStore.portfolioCashPage(portfolioId, fxRates())
            ?: throw com.pfapp.portfolio.core.network.AppError.NotFound("组合不存在")
    }

    override suspend fun addCashEntry(
        portfolioId: String,
        kind: String,
        amount: BigDecimal,
        tradeDate: String,
        note: String?,
    ): String = withContext(io) {
        val id = localStore.addManualCashTx(portfolioId, kind, amount, tradeDate, note, fxRates())
        runCatching { localSnapshots.refreshToday(fxRates()) }
        dataChangeBus.notifyChanged()
        id
    }

    override suspend fun updateCashEntry(
        id: String,
        kind: String,
        amount: BigDecimal,
        tradeDate: String,
        note: String?,
    ): Boolean = withContext(io) {
        val ok = localStore.updateManualCashTx(id, kind, amount, tradeDate, note, fxRates())
        if (ok) {
            runCatching { localSnapshots.refreshToday(fxRates()) }
            dataChangeBus.notifyChanged()
        }
        ok
    }

    override suspend fun deleteCashEntry(id: String): Boolean = withContext(io) {
        val ok = localStore.deleteManualCashTx(id)
        if (ok) {
            runCatching { localSnapshots.refreshToday(fxRates()) }
            dataChangeBus.notifyChanged()
        }
        ok
    }
}