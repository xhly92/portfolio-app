package com.pfapp.portfolio.feature.importflow

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.core.settings.SettingsRepository
import com.pfapp.portfolio.core.settings.SettingsStore
import com.pfapp.portfolio.data.local.portfolio.ImportParser
import com.pfapp.portfolio.data.local.portfolio.LocalSnapshots
import com.pfapp.portfolio.data.local.portfolio.LocalStore
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import javax.inject.Inject

/** 导入意图：自动识别 / 只当持仓 / 只当流水 */
enum class ImportKind(val label: String) {
    AUTO("自动识别"),
    HOLDINGS("持仓"),
    TRANSACTIONS("流水"),
}

data class ImportUiState(
    val text: String = "",
    val kind: ImportKind = ImportKind.AUTO,
    val portfolios: List<PortfolioBrief> = emptyList(),
    val portfolioId: String? = null,
    val result: ImportParser.Result? = null,
    val parsing: Boolean = false,
    val importing: Boolean = false,
    val importedHoldings: Int = 0,
    val importedTxs: Int = 0,
    val failed: List<String> = emptyList(),
    /** 与库内已有流水完全相同的行号（默认跳过，防同一份 CSV 导两遍翻倍） */
    val duplicateTxLines: Set<Int> = emptySet(),
    /** 与库内已有持仓「数量 + 成本」完全相同的标的（导入会加权加仓，重复导会翻倍） */
    val duplicateHoldingKeys: Set<String> = emptySet(),
    /** 勾选后疑似重复也一并导入 */
    val includeDuplicates: Boolean = false,
    /** 上一次导入实际跳过的疑似重复条数 */
    val skippedDuplicates: Int = 0,
) {
    val parsedCount: Int get() = result?.total ?: 0
    val duplicateCount: Int
        get() = (result?.txs?.count { it.line in duplicateTxLines } ?: 0) +
            (result?.holdings?.count { it.symbolKey in duplicateHoldingKeys } ?: 0)
    /** 实际会写入的条数（默认不含疑似重复） */
    val effectiveCount: Int get() = if (includeDuplicates) parsedCount else parsedCount - duplicateCount
    val canImport: Boolean get() = effectiveCount > 0 && !importing && !parsing
}

/**
 * CSV / 券商持仓文本批量导入：
 * 粘贴文本或选 CSV → [parse] 预检（纯解析，不动库）→ [commit] 一次性写入本机 Room。
 *
 * 写入走 `LocalStore` 的既有入口（持仓 `addHolding`、流水 `addTransaction`），
 * 因此流水会自动结算持仓数量与成本，持仓会同步进台账期初，口径和其它页面完全一致。
 */
@HiltViewModel
class ImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val localStore: LocalStore,
    private val localSnapshots: LocalSnapshots,
    private val portfolioRepository: PortfolioRepository,
    private val settingsRepository: SettingsRepository,
    private val settingsStore: SettingsStore,
    private val dataChangeBus: DataChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            // 组合列表：优先当前展示币种，拿不到就 CNY
            val currency = settingsRepository.settings.value.currency
            val list = runCatching { portfolioRepository.portfolios(currency) }.getOrNull().orEmpty()
            _uiState.update { it.copy(portfolios = list, portfolioId = it.portfolioId ?: list.firstOrNull()?.id) }
        }
    }

    fun onTextChange(text: String) {
        _uiState.update {
            it.copy(
                text = text, result = null, importedHoldings = 0, importedTxs = 0, failed = emptyList(),
                duplicateTxLines = emptySet(), duplicateHoldingKeys = emptySet(), skippedDuplicates = 0,
            )
        }
    }

    fun onKindChange(kind: ImportKind) {
        _uiState.update { it.copy(kind = kind, result = null, duplicateTxLines = emptySet(), duplicateHoldingKeys = emptySet()) }
    }

    fun selectPortfolio(id: String) {
        _uiState.update { it.copy(portfolioId = id) }
        // 换了目标组合，疑似重复要按新组合的库内记录重新比对
        val result = _uiState.value.result ?: return
        viewModelScope.launch { markDuplicates(result, id) }
    }

    fun toggleIncludeDuplicates() {
        _uiState.update { it.copy(includeDuplicates = !it.includeDuplicates) }
    }

    /** 预检时与目标组合库内已有记录比对，标出「疑似已存在」（完全一致才算，保守不猜）。 */
    private suspend fun markDuplicates(result: ImportParser.Result, portfolioId: String?) {
        if (portfolioId.isNullOrBlank()) {
            _uiState.update { it.copy(duplicateTxLines = emptySet(), duplicateHoldingKeys = emptySet()) }
            return
        }
        val existing = runCatching { localStore.importExisting(portfolioId) }.getOrNull()
        if (existing == null) {
            _uiState.update { it.copy(duplicateTxLines = emptySet(), duplicateHoldingKeys = emptySet()) }
            return
        }
        _uiState.update {
            it.copy(
                duplicateTxLines = result.txs.filter { row ->
                    ImportParser.txFingerprint(
                        row.symbolKey, row.side, row.tradeDate, row.quantity, row.price, row.amount, row.fee,
                    ) in existing.txKeys
                }.map { it.line }.toSet(),
                duplicateHoldingKeys = result.holdings.filter { row ->
                    ImportParser.holdingFingerprint(row.symbolKey, row.quantity, row.avgCost) in existing.holdingKeys
                }.map { it.symbolKey }.toSet(),
            )
        }
    }

    /** 读 CSV 文件（SAF）：只读取文本内容，授权只在这一次读取里用到 */
    fun loadCsv(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                _messages.trySend("读不到这个文件的内容")
                return@launch
            }
            onTextChange(text)
            _messages.trySend("已读取文件，点「预检」看看解析结果")
        }
    }

    fun parse() {
        val s = _uiState.value
        if (s.text.isBlank()) {
            _messages.trySend("先粘贴内容或选择 CSV 文件")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(parsing = true) }
            val force = when (s.kind) {
                ImportKind.AUTO -> null
                ImportKind.HOLDINGS -> ImportParser.Mode.HOLDINGS
                ImportKind.TRANSACTIONS -> ImportParser.Mode.TRANSACTIONS
            }
            val result = withContext(Dispatchers.Default) { ImportParser.parse(s.text, forceMode = force) }
            _uiState.update { it.copy(parsing = false, result = result) }
            markDuplicates(result, s.portfolioId)
            if (!result.ok) _messages.trySend("没解析出可导入的行，看看下面的错误说明")
        }
    }

    fun commit() {
        val s = _uiState.value
        val result = s.result ?: return
        val portfolioId = s.portfolioId
        if (portfolioId.isNullOrBlank()) {
            _messages.trySend("先选一个组合")
            return
        }
        if (result.total == 0 || s.importing) return
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, failed = emptyList(), skippedDuplicates = 0) }
            var holdings = 0
            var txs = 0
            var skipped = 0
            val failed = mutableListOf<String>()
            // 疑似重复默认跳过（勾选「包含疑似重复」才写入）
            val dupTxLines = if (s.includeDuplicates) emptySet() else s.duplicateTxLines
            val dupHoldingKeys = if (s.includeDuplicates) emptySet() else s.duplicateHoldingKeys
            // 用本机记住的最新汇率结算：否则往人民币组合导美股/港股流水时，已实现盈亏要等下次打开流水页才折算对
            val fx = latestFx()
            result.holdings.forEach { row ->
                if (row.symbolKey in dupHoldingKeys) {
                    skipped++
                    return@forEach
                }
                runCatching {
                    localStore.addHolding(
                        portfolioId = portfolioId,
                        symbolKey = row.symbolKey,
                        market = row.market,
                        assetType = "stock",
                        name = row.name ?: row.symbolKey.substringAfter(':'),
                        currency = row.currency,
                        lastPrice = null,
                        prevClose = null,
                        quantity = row.quantity,
                        avgCost = row.avgCost,
                        fx = fx,
                    )
                }.onSuccess { holdings++ }
                    .onFailure { failed += "第 ${row.line} 行 ${row.symbolKey}：${it.message ?: "写入失败"}" }
            }
            result.txs.sortedWith(compareBy({ it.tradeDate }, { it.line })).forEach { row ->
                if (row.line in dupTxLines) {
                    skipped++
                    return@forEach
                }
                // 按「日期 + 原文行号」升序写：券商导出的 CSV 常是时间倒序，同日买卖的先后顺序不能乱
                runCatching {
                    localStore.addTransaction(
                        portfolioId = portfolioId,
                        symbolKey = row.symbolKey,
                        side = row.side,
                        tradeDate = row.tradeDate,
                        quantity = row.quantity,
                        price = row.price,
                        amount = row.amount,
                        fee = row.fee,
                        note = "批量导入",
                        fx = fx,
                    )
                }.onSuccess { txs++ }
                    .onFailure { failed += "第 ${row.line} 行 ${row.symbolKey}：${it.message ?: "写入失败"}" }
            }
            _uiState.update {
                it.copy(
                    importing = false,
                    importedHoldings = holdings,
                    importedTxs = txs,
                    failed = failed,
                    skippedDuplicates = skipped,
                )
            }
            if (holdings + txs > 0) {
                // 当天导入了新数据：立刻把今天这条净资产 / 组合净值点位刷成导入后的最新值
                runCatching { localSnapshots.refreshToday(fx) }
                dataChangeBus.notifyChanged()
                _messages.trySend(
                    "已导入 $holdings 条持仓、$txs 笔流水" + if (skipped > 0) "，跳过 $skipped 条疑似重复" else "",
                )
                // 写完重新比对：再点一次「确认导入」时，刚写进去的行会被标成疑似重复，默认不会导第二遍
                markDuplicates(result, portfolioId)
            } else if (skipped > 0) {
                _messages.trySend("这 $skipped 条都疑似已存在，没有导入；确要重复导入请勾选「包含疑似重复」")
            }
            if (failed.isNotEmpty()) _messages.trySend("有 ${failed.size} 行没写进去，见下方说明")
        }
    }

    /** 本机记住的最新汇率（与 PortfolioRepositoryImpl 同一口径）；取不到就用 NONE，由后续打开页面时再结算。 */
    private suspend fun latestFx(): FxRates {
        val usd = runCatching { settingsStore.lastFxUsdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO
        val hkd = runCatching { settingsStore.lastFxHkdCny()?.toBigDecimalOrNull() }.getOrNull()
            ?: BigDecimal.ZERO
        return FxRates(usdCny = usd, hkdCny = hkd)
    }
}