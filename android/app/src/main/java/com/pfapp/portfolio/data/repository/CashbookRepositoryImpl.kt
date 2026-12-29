package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.portfolio.CashbookCalc
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.domain.repository.CashAccount
import com.pfapp.portfolio.domain.repository.CashbookRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 日常收支实现：全部落本机 Room（`local_cash_tx`），零后端调用。
 *
 * 业务读写与月度汇总计算一律在 IO 线程执行（不占用主线程，界面层只负责展示）。
 * 写操作成功后广播 [DataChangeBus]：资产页的「本月收支」卡、家庭现金余额、
 * 以及首页/资产页的净资产数字都会静默重算，不需要用户手动下拉。
 */
@Singleton
class CashbookRepositoryImpl @Inject constructor(
    private val localStore: LocalStore,
    private val settingsStore: SettingsStore,
    private val localSnapshots: LocalSnapshots,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : CashbookRepository {

    /** 最后一次已知的汇率组；没有就留 0（不换算，也不放大数字） */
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

    /** 收支联动了家庭现金余额 → 当天净资产点位跟着刷新 */
    private suspend fun refreshTodaySnapshots() {
        runCatching { localSnapshots.refreshToday(fxRates()) }
    }

    override suspend fun transactions(): List<CashbookCalc.Tx> = withContext(io) {
        localStore.cashTxs()
    }

    override suspend fun cashItems(): List<CashAccount> = withContext(io) {
        localStore.cashItems().map { CashAccount(it.id, it.name, it.balance, it.currency, it.isKinship) }
    }

    override suspend fun add(
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String,
    ): String = withContext(io) {
        val id = localStore.addCashTx(
            direction = direction,
            amount = amount,
            category = category,
            date = date.toString(),
            note = note,
            cashItemId = cashItemId,
            tag = tag,
        )
        refreshTodaySnapshots()
        dataChangeBus.notifyChanged()
        id
    }

    override suspend fun update(
        id: String,
        direction: String,
        amount: BigDecimal,
        category: String,
        date: LocalDate,
        note: String?,
        cashItemId: String?,
        tag: String,
    ): Boolean = withContext(io) {
        val ok = localStore.updateCashTx(
            id = id,
            direction = direction,
            amount = amount,
            category = category,
            date = date.toString(),
            note = note,
            cashItemId = cashItemId,
            tag = tag,
        )
        if (ok) {
            refreshTodaySnapshots()
            dataChangeBus.notifyChanged()
        }
        ok
    }

    override suspend fun delete(id: String): Boolean = withContext(io) {
        val ok = localStore.deleteCashTx(id)
        if (ok) {
            refreshTodaySnapshots()
            dataChangeBus.notifyChanged()
        }
        ok
    }

    override suspend fun undoDelete(id: String): Boolean = withContext(io) {
        val ok = localStore.undoDeleteCashTx(id)
        if (ok) {
            refreshTodaySnapshots()
            dataChangeBus.notifyChanged()
        }
        ok
    }

    override suspend fun report(year: Int, month: Int): CashbookCalc.MonthReport = withContext(io) {
        CashbookCalc.report(localStore.cashTxs(), year, month)
    }
}