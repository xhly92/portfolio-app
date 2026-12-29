package com.pfapp.portfolio.navigation

import android.net.Uri

object Routes {
    const val HOME = "home"
    const val ASSETS = "assets"
    /** 日常收支（现金流水）Tab */
    const val CASHBOOK = "cashbook"
    const val ASSET_DETAIL = "assets/detail"
    const val ASSET_TREND = "assets/trend"
    const val ASSET_ALLOCATION = "assets/allocation"
    const val SETTINGS = "settings"
    /** CSV / 券商持仓文本批量导入 */
    const val IMPORT = "import"

    const val ADD_HOLDING_PATTERN = "addHolding?portfolioId={portfolioId}"
    const val HOLDING_DETAIL_PATTERN = "holding/{portfolioId}/{holdingId}"
    const val ASSET_DETAIL_PATTERN = "asset/{symbolKey}"
    const val PORTFOLIO_MANAGE_PATTERN = "portfolio/manage?portfolioId={portfolioId}"
    const val ARTICLE_PATTERN = "article?url={url}&title={title}"
    const val PERFORMANCE_PATTERN = "performance?portfolioId={portfolioId}"
    const val TRANSACTIONS_PATTERN = "transactions?portfolioId={portfolioId}&symbolKey={symbolKey}&side={side}"
    /** 收支月报：年 / 月由收支页传入 */
    const val CASHBOOK_REPORT = "cashbook/report?year={year}&month={month}"
    /** 组合现金明细（首页「现金 明细 ›」进入） */
    const val CASH_PATTERN = "cash?portfolioId={portfolioId}"

    val bottomTabRoutes = setOf(HOME, ASSETS, CASHBOOK, SETTINGS)

    fun cashbookReport(year: Int, month: Int): String = "cashbook/report?year=$year&month=$month"

    fun cashDetail(portfolioId: String): String = "cash?portfolioId=${Uri.encode(portfolioId)}"

    fun addHolding(portfolioId: String?): String =
        if (portfolioId.isNullOrBlank()) "addHolding" else "addHolding?portfolioId=${Uri.encode(portfolioId)}"

    fun holdingDetail(portfolioId: String, holdingId: String): String =
        "holding/${Uri.encode(portfolioId)}/${Uri.encode(holdingId)}"

    fun assetDetail(symbolKey: String): String = "asset/${Uri.encode(symbolKey)}"

    fun portfolioManage(portfolioId: String?): String =
        if (portfolioId.isNullOrBlank()) "portfolio/manage" else "portfolio/manage?portfolioId=${Uri.encode(portfolioId)}"

    fun article(url: String, title: String?): String =
        "article?url=${Uri.encode(url)}&title=${Uri.encode(title.orEmpty())}"

    /** 收益走势页；portfolioId=null 表示「全部资产」 */
    fun performance(portfolioId: String?): String =
        if (portfolioId.isNullOrBlank()) "performance" else "performance?portfolioId=${Uri.encode(portfolioId)}"

    /** 流水页；symbolKey 非空表示只看这个标的（从持仓详情进来），side 非空表示直接开「记一笔」并预选买/卖/分红 */
    fun transactions(portfolioId: String?, symbolKey: String? = null, side: String? = null): String {
        val pid = Uri.encode(portfolioId.orEmpty())
        val sym = Uri.encode(symbolKey.orEmpty())
        val s = Uri.encode(side.orEmpty())
        return "transactions?portfolioId=$pid&symbolKey=$sym&side=$s"
    }
}
