package com.pfapp.portfolio.data.local.portfolio

import com.pfapp.portfolio.core.market.FxRates
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.domain.model.PortfolioSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AI 诊断的**本地脱敏**构造器。
 *
 * 服务端已经不再读个人表（阶段 6 清库），所以脱敏这一步挪到手机上做：
 * 只把「比例 / 收益率 / 标的代码 / 行业」这类结构信息拼成 payload，
 * 绝不包含持仓数量、金额、成本总额、家庭资产具体数额。
 *
 * 结构与后端 `ai_service.desensitize_summary()` 的输出保持一致，服务端会直接拿它喂模型。
 */
@Singleton
class AiPayloadBuilder @Inject constructor(
    private val readModel: LocalReadModel,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    /** 构造结果：payload 本身 + 本地报告落库要用的元信息 */
    data class Built(
        val scopeKey: String,
        val scope: String,
        val portfolioName: String,
        val payload: JsonObject,
        val inputHash: String,
        val holdingsCount: Int,
    )

    private val assetTypeLabels = mapOf(
        "stock" to "股票", "etf" to "ETF", "fund" to "基金", "bond" to "债券",
        "cash" to "现金", "crypto" to "加密货币", "metal" to "贵金属",
    )
    private val marketLabels = mapOf("US" to "美股", "CN" to "A股", "HK" to "港股")

    private data class Row(
        val symbolKey: String,
        val name: String,
        val assetType: String,
        val market: String,
        val sector: String,
        val value: BigDecimal,
        val avgCost: BigDecimal,
        val pnlPct: BigDecimal?,
    )

    suspend fun build(portfolioId: String?, fx: FxRates): Built? = withContext(io) {
        val input = readModel.calcInput("CNY", fx)
        if (input.holdings.isEmpty()) return@withContext null

        val summaries = input.portfolios.mapNotNull { LocalCalc.summary(input, it.id) }
        val rows: List<Row>
        val healthWarnings: List<Pair<String, String>>
        val portfolioName: String
        val scope: String
        val scopeKey: String

        if (portfolioId == null) {
            rows = summaries.flatMap { it.holdings }.map { h ->
                Row(
                    symbolKey = h.symbolKey,
                    name = h.name,
                    assetType = h.assetType,
                    market = h.market,
                    sector = h.sector.orEmpty(),
                    value = h.marketValueDisplay,
                    avgCost = h.avgCost,
                    pnlPct = pnlPctOf(h.lastPrice, h.avgCost),
                )
            }
            healthWarnings = summaries.flatMap { s -> s.health.warnings.map { it.code to it.message } }
            portfolioName = "全部资产"
            scope = "overview"
            scopeKey = "overview"
        } else {
            val summary: PortfolioSummary =
                summaries.firstOrNull { it.portfolio.id == portfolioId } ?: return@withContext null
            rows = summary.holdings.map { h ->
                Row(
                    symbolKey = h.symbolKey,
                    name = h.name,
                    assetType = h.assetType,
                    market = h.market,
                    sector = h.sector.orEmpty(),
                    value = h.marketValueDisplay,
                    avgCost = h.avgCost,
                    pnlPct = pnlPctOf(h.lastPrice, h.avgCost),
                )
            }
            healthWarnings = summary.health.warnings.map { it.code to it.message }
            portfolioName = summary.portfolio.name
            scope = "portfolio"
            scopeKey = "portfolio:$portfolioId"
        }

        // 同一标的可能分散在多个组合：先按 symbolKey 合并市值，再算整体权重
        val merged = rows.groupBy { it.symbolKey.uppercase() }.map { (_, group) ->
            val first = group.first()
            val value = group.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.value, MC) }
            first.copy(value = value)
        }
        val total = merged.fold(BigDecimal.ZERO) { acc, r -> acc.add(r.value, MC) }
        if (total.signum() <= 0) return@withContext null

        val weighted = merged
            .map { it to weightOf(it.value, total) }
            .sortedWith(compareByDescending<Pair<Row, BigDecimal>> { it.second }.thenBy { it.first.symbolKey })

        val top = weighted.take(MAX_HOLDINGS)
        val rest = weighted.drop(MAX_HOLDINGS)

        val holdingsArray = buildJsonArray {
            top.forEach { (row, weight) ->
                add(
                    buildJsonObject {
                        put("symbol", row.symbolKey)
                        put("name", row.name)
                        put("asset_type", row.assetType)
                        put("market", row.market)
                        put("sector", row.sector)
                        put("weight", fmt2(weight))
                        put("pnl_pct", row.pnlPct?.let { fmt2(it) } ?: fmt2(BigDecimal.ZERO))
                        put("avg_cost", fmt2(row.avgCost))
                    }
                )
            }
            if (rest.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("symbol", "__OTHER__")
                        put("name", "其余 ${rest.size} 只")
                        put("weight", fmt2(rest.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.second, MC) }))
                    }
                )
            }
        }

        val payload = buildJsonObject {
            putJsonObject("health") {
                put("score", JsonNull)
                put("grade", JsonNull)
                putJsonArray("warnings") {
                    healthWarnings.distinctBy { it.first }.forEach { (code, message) ->
                        add(
                            buildJsonObject {
                                put("code", code)
                                put("level", "warn")
                                put("title", "")
                                put("message", message)
                                put("deducted", 0)
                            }
                        )
                    }
                }
            }
            putJsonObject("allocation") {
                put("by_asset_type", allocationArray(weighted, total) { it.assetType })
                put("by_market", allocationArray(weighted, total) { it.market })
                put("by_sector", allocationArray(weighted, total) { it.sector })
            }
            put("holdings_count", merged.size)
            put("holdings", holdingsArray)

            // 「全部资产」范围把家庭资产（现金、大额、其他、负债）一起纳入，与原来服务端口径一致；
            // 仍然只传比例与负债率，不传任何绝对金额。
            if (portfolioId == null) {
                val family = LocalCalc.familySummary(input)
                val categoriesTotal = family.categories.fold(BigDecimal.ZERO) { acc, c -> acc.add(c.value, MC) }
                putJsonObject("wealth") {
                    put("total_assets", "—")
                    put("total_liabilities", "—")
                    put("net_worth", "—")
                    put("debt_ratio", fmt2(family.debtRatio))
                    put("investment_value", "—")
                    putJsonArray("categories") {
                        family.categories.forEach { c ->
                            add(
                                buildJsonObject {
                                    put("key", c.key)
                                    put("label", c.label)
                                    put("amount", "—")
                                    put(
                                        "weight",
                                        fmt2(
                                            if (categoriesTotal.signum() == 0) {
                                                BigDecimal.ZERO
                                            } else {
                                                c.value.multiply(BigDecimal(100), MC).divide(categoriesTotal, MC)
                                            }
                                        )
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        Built(
            scopeKey = scopeKey,
            scope = scope,
            portfolioName = portfolioName,
            payload = payload,
            inputHash = hashOf(payload),
            holdingsCount = merged.size,
        )
    }

    private fun allocationArray(
        weighted: List<Pair<Row, BigDecimal>>,
        total: BigDecimal,
        keyOf: (Row) -> String,
    ): JsonArray {
        val grouped = linkedMapOf<String, BigDecimal>()
        weighted.forEach { (row, _) ->
            val key = keyOf(row).ifBlank { "other" }
            grouped[key] = (grouped[key] ?: BigDecimal.ZERO).add(row.value, MC)
        }
        return buildJsonArray {
            grouped.entries
                .sortedByDescending { it.value }
                .forEach { (key, value) ->
                    add(
                        buildJsonObject {
                            put("label", labelOf(key))
                            put("weight", fmt2(weightOf(value, total)))
                        }
                    )
                }
        }
    }

    private fun labelOf(key: String): String =
        assetTypeLabels[key] ?: marketLabels[key] ?: if (key.isBlank() || key == "other") "其他" else key

    private fun weightOf(value: BigDecimal, total: BigDecimal): BigDecimal =
        if (total.signum() == 0) BigDecimal.ZERO
        else value.multiply(BigDecimal(100), MC).divide(total, MC)

    private fun pnlPctOf(price: BigDecimal, avgCost: BigDecimal): BigDecimal? =
        if (avgCost.signum() == 0) null
        else price.subtract(avgCost, MC).multiply(BigDecimal(100), MC).divide(avgCost, MC)

    private fun fmt2(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_UP).toPlainString()

    /** 只看结构的哈希：代码 + 1 位小数权重 + 行业，用来判断「要不要重算」。 */
    private fun hashOf(payload: JsonObject): String {
        val sb = StringBuilder()
        (payload["holdings"] as? JsonArray)?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val symbol = (o["symbol"] as? JsonPrimitive)?.content.orEmpty()
            if (symbol == "__OTHER__") return@forEach
            val weight = (o["weight"] as? JsonPrimitive)?.content.orEmpty()
            val sector = (o["sector"] as? JsonPrimitive)?.content.orEmpty()
            sb.append(symbol).append('|')
                .append(runCatching { BigDecimal(weight).setScale(1, RoundingMode.HALF_UP) }.getOrDefault(BigDecimal.ZERO))
                .append('|').append(sector).append('\n')
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_HOLDINGS = 15
        val MC = java.math.MathContext(34, RoundingMode.HALF_UP)
    }
}