package com.pfapp.portfolio.data.mapper

import com.pfapp.portfolio.data.api.AiDiagnosisStateOutDto
import com.pfapp.portfolio.data.api.AiDimensionOutDto
import com.pfapp.portfolio.data.api.AiQuotaOutDto
import com.pfapp.portfolio.data.api.AiReportOutDto
import com.pfapp.portfolio.data.api.AiRiskItemOutDto
import com.pfapp.portfolio.data.api.AiRiskOutDto
import com.pfapp.portfolio.data.api.AiSuggestionOutDto
import com.pfapp.portfolio.data.api.AlertOutDto
import com.pfapp.portfolio.data.api.AllocationItemOutDto
import com.pfapp.portfolio.data.api.AllocationOutDto
import com.pfapp.portfolio.data.api.AssetDetailOutDto
import com.pfapp.portfolio.data.api.AssetSearchItemOutDto
import com.pfapp.portfolio.data.api.DividendBlockOutDto
import com.pfapp.portfolio.data.api.DividendItemOutDto
import com.pfapp.portfolio.data.api.FeedItemOutDto
import com.pfapp.portfolio.data.api.FeedOutDto
import com.pfapp.portfolio.data.api.FxDto
import com.pfapp.portfolio.data.api.HealthOutDto
import com.pfapp.portfolio.data.api.HoldingViewDto
import com.pfapp.portfolio.data.api.InsightsOutDto
import com.pfapp.portfolio.data.api.FamilyAssetCategoryOutDto
import com.pfapp.portfolio.data.api.FamilyAssetItemOutDto
import com.pfapp.portfolio.data.api.FamilyAssetSnapshotListOutDto
import com.pfapp.portfolio.data.api.FamilyAssetSnapshotOutDto
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.api.MonthlyChangeOutDto
import com.pfapp.portfolio.data.api.MonthlyChangesOutDto
import com.pfapp.portfolio.data.api.NetWorthPointOutDto
import com.pfapp.portfolio.data.api.NetWorthSeriesOutDto
import com.pfapp.portfolio.data.api.NetWorthSummaryOutDto
import com.pfapp.portfolio.data.api.MarketRefreshOutDto
import com.pfapp.portfolio.data.api.MarketStatusItemOutDto
import com.pfapp.portfolio.data.api.MarketStatusOutDto
import com.pfapp.portfolio.data.api.NewsBlockOutDto
import com.pfapp.portfolio.data.api.NewsItemOutDto
import com.pfapp.portfolio.data.api.OverviewOutDto
import com.pfapp.portfolio.data.api.PerformanceCurveOutDto
import com.pfapp.portfolio.data.api.PerformancePointOutDto
import com.pfapp.portfolio.data.api.PortfolioBriefOutDto
import com.pfapp.portfolio.data.api.PortfolioOutDto
import com.pfapp.portfolio.data.api.PortfolioSummaryOutDto
import com.pfapp.portfolio.data.api.RatingActionOutDto
import com.pfapp.portfolio.data.api.RatingBlockOutDto
import com.pfapp.portfolio.data.api.RatingPeriodOutDto
import com.pfapp.portfolio.data.api.SentimentOutDto
import com.pfapp.portfolio.data.api.SnapshotPointOutDto
import com.pfapp.portfolio.data.api.TodayPnlOutDto
import com.pfapp.portfolio.data.api.WarningOutDto
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.model.AiDimension
import com.pfapp.portfolio.domain.model.AiQuota
import com.pfapp.portfolio.domain.model.AiReport
import com.pfapp.portfolio.domain.model.AiRisk
import com.pfapp.portfolio.domain.model.AiRiskItem
import com.pfapp.portfolio.domain.model.AiSuggestion
import com.pfapp.portfolio.domain.model.Alert
import com.pfapp.portfolio.domain.model.Allocation
import com.pfapp.portfolio.domain.model.AllocationSlice
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.model.AssetOption
import com.pfapp.portfolio.domain.model.DividendBlock
import com.pfapp.portfolio.domain.model.DividendItem
import com.pfapp.portfolio.domain.model.Feed
import com.pfapp.portfolio.domain.model.FeedItem
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetCategorySummary
import com.pfapp.portfolio.domain.model.FamilyAssetItem
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.MonthlyChange
import com.pfapp.portfolio.domain.model.NetWorthPoint
import com.pfapp.portfolio.domain.model.NetWorthSeries
import com.pfapp.portfolio.domain.model.NetWorthSummary
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.model.FixedKind
import com.pfapp.portfolio.domain.model.MetalForm
import com.pfapp.portfolio.domain.model.MetalKind
import com.pfapp.portfolio.domain.model.Fx
import com.pfapp.portfolio.domain.model.Health
import com.pfapp.portfolio.domain.model.HoldingBasic
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.model.MarketRefreshResult
import com.pfapp.portfolio.domain.model.MarketStatus
import com.pfapp.portfolio.domain.model.MarketStatusSnapshot
import com.pfapp.portfolio.domain.model.NewsBlock
import com.pfapp.portfolio.domain.model.NewsItem
import com.pfapp.portfolio.domain.model.Overview
import com.pfapp.portfolio.domain.model.PerformanceCurve
import com.pfapp.portfolio.domain.model.PerformancePoint
import com.pfapp.portfolio.domain.model.PortfolioBrief
import com.pfapp.portfolio.domain.model.PortfolioInfo
import com.pfapp.portfolio.domain.model.PortfolioSummary
import com.pfapp.portfolio.domain.model.RatingAction
import com.pfapp.portfolio.domain.model.RatingBlock
import com.pfapp.portfolio.domain.model.RatingPeriod
import com.pfapp.portfolio.domain.model.SnapshotPoint
import com.pfapp.portfolio.domain.model.TodayPnl
import com.pfapp.portfolio.domain.model.Warning
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

private fun String?.dec(): BigDecimal = this?.toBigDecimalOrNull() ?: BigDecimal.ZERO

private fun String?.decOrNull(): BigDecimal? = this?.toBigDecimalOrNull()

/** 「2027-12-24」→ LocalDate */
private fun String?.localDateOrNull(): LocalDate? {
    if (this.isNullOrBlank()) return null
    return runCatching { LocalDate.parse(this.take(10)) }.getOrNull()
}

private fun String?.instantOrNull(): Instant? {
    if (this.isNullOrBlank()) return null
    val raw = this.trim()
    return runCatching { OffsetDateTime.parse(raw).toInstant() }
        .recoverCatching { Instant.parse(raw) }
        // 后端会返回不带时区的 UTC 时间（如 2026-12-24T11:03:21.410321），按 UTC 解释，
        // 否则解析失败会一路变成 null，界面上的时间就显示成「—」
        .recoverCatching { LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC) }
        .recoverCatching {
            LocalDateTime.parse(raw.replace(' ', 'T')).toInstant(ZoneOffset.UTC)
        }
        .getOrNull()
}

// ---------- Fx / 市场 ----------

fun FxDto.toDomain(): Fx = Fx(usdCny = usdCny.dec(), date = date, source = source)

fun MarketStatusItemOutDto.toDomain(): MarketStatus = MarketStatus(market = market, label = label, isOpen = isOpen)

fun MarketStatusOutDto.toDomain(): MarketStatusSnapshot = MarketStatusSnapshot(
    fx = fx.toDomain(),
    markets = marketStatus.map { it.toDomain() },
    serverTime = serverTime.instantOrNull(),
)

fun MarketRefreshOutDto.toDomain(): MarketRefreshResult = MarketRefreshResult(
    updated = updated,
    failed = failed,
    fxUpdated = fxUpdated,
)

// ---------- 汇总/体检/分布 ----------

fun TodayPnlOutDto.toDomain(): TodayPnl = TodayPnl(
    market = market,
    label = label,
    currency = currency,
    amount = amount.dec(),
    amountDisplay = amountDisplay.dec(),
    pct = pct.dec(),
)

fun WarningOutDto.toDomain(): Warning = Warning(
    code = code,
    level = level,
    title = title,
    message = message,
    symbols = symbols,
    deducted = deducted,
)

fun HealthOutDto.toDomain(): Health = Health(
    score = score,
    grade = grade,
    gradeLabel = gradeLabel,
    warnings = warnings.map { it.toDomain() },
)

fun AllocationItemOutDto.toDomain(): AllocationSlice = AllocationSlice(
    key = key,
    label = label,
    weight = weight.dec(),
    value = value.dec(),
    isOpen = isOpen,
)

fun AllocationOutDto.toDomain(): Allocation = Allocation(
    byAssetType = byAssetType.map { it.toDomain() },
    byMarket = byMarket.map { it.toDomain() },
    byCurrency = byCurrency.map { it.toDomain() },
    bySector = bySector.map { it.toDomain() },
)

fun HoldingViewDto.toDomain(): HoldingBasic = HoldingBasic(
    id = id,
    symbolKey = symbolKey,
    symbol = symbol,
    market = market,
    assetType = assetType,
    name = name,
    currency = currency,
    sector = sector,
    quantity = quantity.dec(),
    avgCost = avgCost.dec(),
    lastPrice = lastPrice.dec(),
    prevClose = prevClose.decOrNull(),
    priceTs = priceTs.instantOrNull(),
    priceSource = priceSource,
    stale = stale,
    marketValue = marketValue.dec(),
    marketValueDisplay = marketValueDisplay.dec(),
    weight = weight.dec(),
    pnl = pnl.dec(),
    pnlDisplay = pnlDisplay.dec(),
    pnlPct = pnlPct.dec(),
    todayPnl = todayPnl.decOrNull(),
    todayPnlPct = todayPnlPct.decOrNull(),
    todayChange = todayChange.decOrNull(),
    todayPnlDisplay = todayPnlDisplay.decOrNull(),
    todayContributionPct = todayContributionPct.decOrNull(),
)

fun PortfolioBriefOutDto.toDomain(): PortfolioBrief = PortfolioBrief(
    id = id,
    name = name,
    baseCurrency = baseCurrency,
    holdingsCount = holdingsCount,
    totalValue = totalValue.dec(),
    totalCost = totalCost.dec(),
    totalPnl = totalPnl.dec(),
    totalPnlPct = totalPnlPct.dec(),
    todayPnl = todayPnl.map { it.toDomain() },
    healthScore = healthScore,
    healthGrade = healthGrade,
    realizedPnl = realizedPnl.dec(),
    realizedPnlBase = realizedPnlBase.dec(),
)

fun PortfolioOutDto.toDomain(): PortfolioInfo = PortfolioInfo(
    id = id,
    name = name,
    baseCurrency = baseCurrency,
    createdAt = createdAt.instantOrNull(),
    realizedPnl = realizedPnl.dec(),
)

fun OverviewOutDto.toDomain(): Overview = Overview(
    displayCurrency = displayCurrency,
    fx = fx.toDomain(),
    marketStatus = marketStatus.map { it.toDomain() },
    totalValue = totalValue.dec(),
    totalCost = totalCost.dec(),
    totalPnl = totalPnl.dec(),
    totalPnlPct = totalPnlPct.dec(),
    todayPnl = todayPnl.map { it.toDomain() },
    health = health.toDomain(),
    allocation = allocation.toDomain(),
    holdings = holdings.map { it.toDomain() },
    portfolios = portfolios.map { it.toDomain() },
    generatedAt = generatedAt.instantOrNull(),
    prevValueDisplay = prevValueDisplay.dec(),
    realizedPnl = realizedPnl.dec(),
)

fun PortfolioSummaryOutDto.toDomain(): PortfolioSummary = PortfolioSummary(
    portfolio = portfolio.toDomain(),
    displayCurrency = displayCurrency,
    fx = fx.toDomain(),
    marketStatus = marketStatus.map { it.toDomain() },
    totalValue = totalValue.dec(),
    totalCost = totalCost.dec(),
    totalPnl = totalPnl.dec(),
    totalPnlPct = totalPnlPct.dec(),
    todayPnl = todayPnl.map { it.toDomain() },
    health = health.toDomain(),
    allocation = allocation.toDomain(),
    holdings = holdings.map { it.toDomain() },
    generatedAt = generatedAt.instantOrNull(),
    prevValueDisplay = prevValueDisplay.dec(),
    realizedPnl = realizedPnl.dec(),
)

// ---------- 快照 / 标的 ----------

fun SnapshotPointOutDto.toDomain(): SnapshotPoint = SnapshotPoint(
    date = date,
    totalValue = totalValue.dec(),
    totalCost = totalCost.dec(),
    pnl = pnl.dec(),
    pnlPct = pnlPct.dec(),
)

fun AssetSearchItemOutDto.toDomain(): AssetOption = AssetOption(
    symbolKey = symbolKey,
    symbol = symbol,
    market = market,
    assetType = assetType,
    name = name,
    pinyin = pinyin,
    currency = currency,
    lastPrice = lastPrice.decOrNull(),
    prevClose = prevClose.decOrNull(),
    pctChg = pctChg.decOrNull(),
)

fun AssetDetailOutDto.toDomain(): AssetDetail = AssetDetail(
    symbolKey = symbolKey,
    symbol = symbol,
    market = market,
    assetType = assetType,
    name = name,
    pinyin = pinyin,
    currency = currency,
    sector = sector,
    sectorSource = sectorSource,
    lastPrice = lastPrice.decOrNull(),
    prevClose = prevClose.decOrNull(),
    pctChg = pctChg.decOrNull(),
    priceTs = priceTs.instantOrNull(),
    priceSource = priceSource,
    stale = stale,
)

// ---------- 资讯 / 评级 / 分红 / 动态流 ----------

fun NewsItemOutDto.toDomain(): NewsItem = NewsItem(
    id = id,
    kind = kind,
    title = title,
    summary = summary,
    source = source,
    url = url,
    publishedAt = publishedAt.instantOrNull(),
    symbolKey = symbolKey,
)

fun NewsBlockOutDto.toDomain(): NewsBlock = NewsBlock(
    available = available,
    reason = reason,
    source = source,
    items = items.map { it.toDomain() },
)

fun RatingPeriodOutDto.toDomain(): RatingPeriod = RatingPeriod(
    period = period,
    strongBuy = strongBuy,
    buy = buy,
    hold = hold,
    sell = sell,
    strongSell = strongSell,
)

fun RatingActionOutDto.toDomain(): RatingAction = RatingAction(
    date = date,
    firm = firm,
    fromGrade = fromGrade,
    toGrade = toGrade,
    action = action,
    title = title,
    url = url,
)

fun RatingBlockOutDto.toDomain(): RatingBlock = RatingBlock(
    available = available,
    reason = reason,
    source = source,
    periods = periods.map { it.toDomain() },
    actions = actions.map { it.toDomain() },
)

fun DividendItemOutDto.toDomain(): DividendItem = DividendItem(
    exDate = exDate,
    payDate = payDate,
    amount = amount.dec(),
)

fun DividendBlockOutDto.toDomain(): DividendBlock = DividendBlock(
    available = available,
    reason = reason,
    source = source,
    currency = currency,
    frequency = frequency,
    ttmAmount = ttmAmount.decOrNull(),
    yieldPct = yieldPct.decOrNull(),
    items = items.map { it.toDomain() },
)

fun AlertOutDto.toDomain(): Alert = Alert(
    code = code,
    level = level,
    title = title,
    message = message,
    symbols = symbols,
    source = source,
)

fun InsightsOutDto.toDomain(): Insights = Insights(
    symbolKey = symbolKey,
    market = market,
    asOf = asOf.instantOrNull(),
    news = news.toDomain(),
    rating = rating.toDomain(),
    dividends = dividends.toDomain(),
    warnings = warnings.map { it.toDomain() },
)

fun FeedItemOutDto.toDomain(): FeedItem = FeedItem(
    id = id,
    kind = kind,
    title = title,
    summary = summary,
    source = source,
    url = url,
    publishedAt = publishedAt.instantOrNull(),
    symbolKey = symbolKey,
    level = level,
    sentiment = sentiment?.label,
)

fun FeedOutDto.toDomain(): Feed = Feed(
    scope = scope,
    asOf = asOf.instantOrNull(),
    items = items.map { it.toDomain() },
    hasMore = hasMore,
)

/** 本地缓存用：把领域对象写回后端同构 DTO，读回时继续复用 toDomain */
fun Feed.toDto(): FeedOutDto = FeedOutDto(
    scope = scope,
    asOf = asOf?.toString(),
    items = items.map { it.toDto() },
    hasMore = hasMore,
)

fun FeedItem.toDto(): FeedItemOutDto = FeedItemOutDto(
    id = id,
    kind = kind,
    title = title,
    summary = summary,
    source = source,
    url = url,
    publishedAt = publishedAt?.toString(),
    symbolKey = symbolKey,
    level = level,
    sentiment = sentiment?.let { SentimentOutDto(label = it, score = null) },
)

// ---------- 家庭资产 ----------

fun FamilyAssetItemOutDto.toDomain(): FamilyAssetItem = FamilyAssetItem(
    id = id,
    category = FamilyAssetCategory.fromKey(category),
    name = name,
    amount = amount.dec(),
    currency = currency,
    amountCny = amountCny.dec(),
    note = note,
    updatedAt = updatedAt.instantOrNull(),
    fixedKind = if (category == "fixed") FixedKind.fromKey(subType) else null,
    annualRate = annualRate.decOrNull(),
    annualInterest = annualInterest.decOrNull(),
    maturityDate = maturityDate.localDateOrNull(),
    daysToMaturity = daysToMaturity,
    startDate = startDate.localDateOrNull(),
    termDays = termDays,
    matureInterest = matureInterest.decOrNull(),
    metalKind = if (category == "metal") MetalKind.fromKey(metalKind) else null,
    metalForm = if (category == "metal") MetalForm.fromKey(metalForm) else null,
    grams = grams.decOrNull(),
    unitPrice = unitPrice.decOrNull(),
)

fun FamilyAssetCategoryOutDto.toDomain(): FamilyAssetCategorySummary = FamilyAssetCategorySummary(
    key = key,
    label = label,
    value = value.dec(),
    weight = weight.dec(),
    count = count,
    isAuto = isAuto,
    isLiability = isLiability,
)

fun FamilyAssetSummaryOutDto.toDomain(): FamilyAssetSummary = FamilyAssetSummary(
    currency = currency,
    totalAssets = totalAssets.dec(),
    totalLiabilities = totalLiabilities.dec(),
    netWorth = netWorth.dec(),
    debtRatio = debtRatio.dec(),
    monthDelta = monthDelta.decOrNull(),
    monthDeltaPct = monthDeltaPct.decOrNull(),
    monthLabel = monthLabel,
    updatedAt = updatedAt.instantOrNull(),
    investmentValue = investment.value.dec(),
    investmentPortfoliosCount = investment.portfoliosCount,
    categories = categories.map { it.toDomain() },
    items = items.map { it.toDomain() },
    hintBigAssetWithoutLiability = hints.bigAssetWithoutLiability,
    fixedWeightedRate = fixedStats.weightedRate.decOrNull(),
    fixedAnnualInterest = fixedStats.annualInterest.dec(),
    fixedDueIn90d = fixedStats.dueIn90d.dec(),
    fixedNextMaturity = fixedStats.nextMaturity.localDateOrNull(),
    fixedRatedAmount = fixedStats.ratedAmount.dec(),
    fixedTotalInterest = fixedStats.totalInterest.dec(),
    fixedInterestCount = fixedStats.interestCount,
)

fun FamilyAssetSnapshotOutDto.toDomain(): FamilyAssetSnapshot = FamilyAssetSnapshot(
    month = month,
    totalAssets = totalAssets.dec(),
    totalLiabilities = totalLiabilities.dec(),
    netWorth = netWorth.dec(),
    delta = delta.decOrNull(),
    createdAt = createdAt.instantOrNull(),
)

fun FamilyAssetSnapshotListOutDto.toDomain(): List<FamilyAssetSnapshot> = points.map { it.toDomain() }

fun NetWorthPointOutDto.toDomain(): NetWorthPoint = NetWorthPoint(
    date = date,
    month = month,
    totalAssets = totalAssets.dec(),
    totalLiabilities = totalLiabilities.dec(),
    netWorth = netWorth.dec(),
    delta = delta.decOrNull(),
    deltaPct = deltaPct.decOrNull(),
    source = source,
)

fun NetWorthSummaryOutDto.toDomain(): NetWorthSummary = NetWorthSummary(
    firstDate = firstDate,
    lastDate = lastDate,
    first = first.decOrNull(),
    last = last.decOrNull(),
    change = change.decOrNull(),
    changePct = changePct.decOrNull(),
    max = max.decOrNull(),
    min = min.decOrNull(),
    maxDrawdown = maxDrawdown.decOrNull(),
    avgMonthlyChange = avgMonthlyChange.decOrNull(),
    months = months,
)

fun NetWorthSeriesOutDto.toDomain(): NetWorthSeries = NetWorthSeries(
    range = range,
    granularity = granularity,
    points = points.map { it.toDomain() },
    summary = summary.toDomain(),
)

fun MonthlyChangeOutDto.toDomain(): MonthlyChange = MonthlyChange(
    month = month,
    date = date,
    netWorth = netWorth.dec(),
    totalAssets = totalAssets.dec(),
    totalLiabilities = totalLiabilities.dec(),
    delta = delta.decOrNull(),
    deltaPct = deltaPct.decOrNull(),
    changeBy = changeBy?.mapValues { it.value?.decOrNull() },
    source = source,
)

fun MonthlyChangesOutDto.toDomain(): List<MonthlyChange> = items.map { it.toDomain() }

// ---------- 收益走势（日 / 周 / 月 / 年） ----------

fun PerformancePointOutDto.toDomain(): PerformancePoint = PerformancePoint(
    label = label,
    value = value.dec(),
    returnPct = returnPct.dec(),
)

fun PerformanceCurveOutDto.toDomain(): PerformanceCurve = PerformanceCurve(
    range = range,
    currency = currency,
    points = points.map { it.toDomain() },
    baseValue = baseValue.dec(),
    rangeReturn = rangeReturn.dec(),
    rangeReturnPct = rangeReturnPct.dec(),
    startDate = startDate,
    endDate = endDate,
    estimated = estimated,
)

// ---------- AI 诊断 ----------

fun AiRiskOutDto.toDomain(): AiRisk = AiRisk(level = level, title = title, detail = detail)

fun AiSuggestionOutDto.toDomain(): AiSuggestion = AiSuggestion(title = title, detail = detail, stage = stage)

fun AiDimensionOutDto.toDomain(): AiDimension = AiDimension(
    id = id, name = name, score = score, weight = weight, weighted = weighted,
    status = status, problems = problems, basis = basis, infoGap = infoGap,
)

fun AiRiskItemOutDto.toDomain(): AiRiskItem = AiRiskItem(priority = priority, risk = risk, impact = impact, trigger = trigger)

fun AiReportOutDto.toDomain(): AiReport = AiReport(
    id = id,
    headline = headline,
    summary = summary,
    risks = risks.map { it.toDomain() },
    suggestions = suggestions.map { it.toDomain() },
    watch = watch,
    disclaimer = disclaimer,
    healthScore = healthScore,
    model = model,
    createdAt = createdAt.instantOrNull(),
    overview = overview,
    totalScore = totalScore,
    grade = grade,
    dimensions = dimensions.map { it.toDomain() },
    riskList = riskList.map { it.toDomain() },
    infoGaps = infoGaps,
)

fun AiQuotaOutDto.toDomain(): AiQuota = AiQuota(limit = limit, used = used, remaining = remaining)

fun AiDiagnosisStateOutDto.toDomain(): AiDiagnosisState = AiDiagnosisState(
    enabled = enabled,
    scope = scope,
    portfolioName = portfolioName,
    canGenerate = canGenerate,
    reason = reason,
    isCached = isCached,
    isStale = isStale,
    report = report?.toDomain(),
    quota = quota.toDomain(),
)